import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import '../../account/data/address_store.dart';
import '../../account/data/wallet_store.dart';
import '../../auth/data/session.dart';
import '../domain/booking.dart';
import 'payments.dart';

/// The booking being set up, from the Schedule or Instant screen to payment.
class DraftNotifier extends Notifier<BookingDraft?> {
  @override
  BookingDraft? build() => null;

  void set(BookingDraft draft) => state = draft;
  void clear() => state = null;
}

final draftProvider = NotifierProvider<DraftNotifier, BookingDraft?>(
  DraftNotifier.new,
);

/// The service being booked, shown on checkout. Home's Schedule and Instant
/// book a general "Home help" visit.
class SelectedServiceNotifier extends Notifier<String> {
  @override
  String build() => 'Home help';

  void set(String title) => state = title;
}

final selectedServiceProvider =
    NotifierProvider<SelectedServiceNotifier, String>(
      SelectedServiceNotifier.new,
    );

/// How the customer pays. Shown on the checkout bar.
class PaymentMethod {
  const PaymentMethod(this.id, this.label);

  /// A typed UPI id travels as "upi:name@bank".
  static const upiIdPrefix = 'upi:';

  final String id;
  final String label;
}

const upiApps = [
  PaymentMethod('gpay', 'GPay UPI'),
  PaymentMethod('phonepe', 'PhonePe UPI'),
  PaymentMethod('paytm', 'Paytm UPI'),
  PaymentMethod('bhim', 'BHIM UPI'),
];

class PaymentMethodNotifier extends Notifier<PaymentMethod> {
  @override
  PaymentMethod build() => upiApps.first;

  void select(PaymentMethod m) => state = m;
}

final paymentMethodProvider =
    NotifierProvider<PaymentMethodNotifier, PaymentMethod>(
      PaymentMethodNotifier.new,
    );

/// One attempt to buy a draft. Reusing it makes a retry safe.
class _Attempt {
  _Attempt(this.draft);

  final BookingDraft draft;
  final createKey = Backend.newKey();
  String payKey = Backend.newKey();
  String? bookingId;
  String? paidWith;
}

/// All of the customer's bookings, newest first.
class BookingStore extends Notifier<List<Booking>> {
  int _seq = 1000;

  _Attempt? _attempt;

  @override
  List<Booking> build() {
    if (ref.watch(backendProvider) != null &&
        ref.watch(sessionProvider.select((s) => s.phone)) != null) {
      Future.microtask(refresh);
    }
    return const [];
  }

  Backend? get _backend => ref.read(backendProvider);

  Future<void> refresh() async {
    final backend = _backend;
    if (backend == null) return;
    try {
      final list = await backend.get('/bookings') as List;
      state = [
        for (final b in list.cast<Map<String, dynamic>>()) Booking.fromJson(b),
      ];
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  /// Reloads one visit, e.g. while it is on screen. Failures are ignored:
  /// the next poll tries again.
  Future<void> reload(String id) async {
    final backend = _backend;
    if (backend == null) return;
    try {
      _put(await backend.get('/bookings/$id'));
    } on AppException {
      // Keep what is shown.
    }
  }

  Booking _put(Object? json) {
    final booking = Booking.fromJson(json! as Map<String, dynamic>);
    state = state.any((b) => b.id == booking.id)
        ? [for (final b in state) b.id == booking.id ? booking : b]
        : [booking, ...state];
    return booking;
  }

  /// Creates the visit on the server and pays for it. Returns the paid
  /// booking, or null when the payment was declined. Only with a backend.
  Future<Booking?> checkout(BookingDraft draft, PaymentMethod method) async {
    final backend = _backend!;
    final attempt = identical(_attempt?.draft, draft)
        ? _attempt!
        : _attempt = _Attempt(draft);
    if (attempt.bookingId == null) {
      final address = ref.read(selectedAddressProvider);
      final created = await backend.post('/bookings', {
        'kind': draft.instant ? 'INSTANT' : 'SCHEDULED',
        'serviceTitle': draft.serviceTitle,
        'minutes': draft.minutes,
        if (!draft.instant) 'startAt': draft.start.toUtc().toIso8601String(),
        'preferredExpertId': ?draft.expertId,
        if (address.id.isNotEmpty) 'addressId': address.id,
      }, attempt.createKey) as Map<String, dynamic>;
      attempt.bookingId = created['id'] as String;
    }
    // A different way of paying is a new payment, not a retry of the old one.
    if (attempt.paidWith != method.id) {
      if (attempt.paidWith != null) attempt.payKey = Backend.newKey();
      attempt.paidWith = method.id;
    }
    final result = await backend.post(
      '/bookings/${attempt.bookingId}/pay',
      paymentBody(method),
      attempt.payKey,
    ) as Map<String, dynamic>;
    final paid = await settlePayment(
      backend,
      result['payment'] as Map<String, dynamic>,
    );
    if (!paid) {
      attempt.payKey = Backend.newKey();
      return null;
    }
    final booking = _put(await backend.get('/bookings/${attempt.bookingId}'));
    _attempt = null;
    await ref.read(walletProvider.notifier).refresh();
    return booking;
  }

  /// Turns the draft into a paid booking and returns it. Demo only.
  Booking create(BookingDraft draft, {required String paidWith}) {
    _seq += 1;
    final id = 'HC$_seq';
    final otp = (_seq * 7919 % 900 + 100).toString();
    final booking = Booking(
      id: id,
      draft: draft,
      address: ref.read(selectedAddressProvider),
      status: BookingStatus.confirmed,
      paidWith: paidWith,
      checkInOtp: otp,
      checkOutOtp: (int.parse(otp) * 3 % 900 + 100).toString(),
      createdAt: DateTime.now(),
      expert: draft.instant && draft.expertName != null
          ? Expert(name: draft.expertName!, rating: 4.8)
          : null,
    );
    state = [booking, ...state];
    return booking;
  }

  void update(String id, Booking Function(Booking b) change) {
    state = [for (final b in state) b.id == id ? change(b) : b];
  }

  Future<void> cancel(String id) async {
    final backend = _backend;
    if (backend == null) {
      update(id, (b) => b.copyWith(status: BookingStatus.cancelled));
      return;
    }
    _put(await backend.post('/bookings/$id/cancel'));
    await ref.read(walletProvider.notifier).refresh();
  }

  /// Demo only: steps a booking to its next stage so every screen can be seen.
  /// With a server the stages follow the expert's app.
  void advance(String id) {
    update(id, (b) {
      final now = DateTime.now();
      switch (b.status) {
        case BookingStatus.confirmed:
          return b.copyWith(
            status: BookingStatus.arrived,
            arrivedAt: now,
            expert: b.expert ?? const Expert(name: 'Sunita Rao', rating: 4.8),
          );
        case BookingStatus.arrived:
          return b.copyWith(status: BookingStatus.inProgress, startedAt: now);
        case BookingStatus.inProgress:
          // Jump to the last two minutes so the end of the visit can be seen.
          return b.copyWith(
            status: BookingStatus.aboutToEnd,
            startedAt: now.subtract(
              Duration(seconds: b.totalMinutes * 60 - 125),
            ),
          );
        case BookingStatus.aboutToEnd:
          return b.copyWith(status: BookingStatus.completed);
        case BookingStatus.completed:
        case BookingStatus.cancelled:
          return b;
      }
    });
  }

  /// Adds paid time to a running visit. False when the payment was declined.
  Future<bool> extend(
    String id, {
    required int minutes,
    required int price,
    PaymentMethod? method,
    String? key,
  }) async {
    final backend = _backend;
    if (backend != null) {
      final result = await backend.post('/bookings/$id/extend', {
        'minutes': minutes,
        'payment': paymentBody(method ?? upiApps.first),
      }, key ?? Backend.newKey()) as Map<String, dynamic>;
      final paid = await settlePayment(
        backend,
        result['payment'] as Map<String, dynamic>,
      );
      await reload(id);
      await ref.read(walletProvider.notifier).refresh();
      return paid;
    }
    update(
      id,
      (b) => b.copyWith(
        extraMinutes: b.extraMinutes + minutes,
        extraPaid: b.extraPaid + price,
        status: BookingStatus.inProgress,
      ),
    );
    return true;
  }

  Future<void> rate(
    String id, {
    required int stars,
    bool extraStar = false,
    bool? favourite,
  }) async {
    final backend = _backend;
    if (backend == null) {
      update(
        id,
        (b) => b.copyWith(
          rating: stars,
          extraStar: extraStar,
          favourited: favourite,
        ),
      );
      return;
    }
    _put(
      await backend.post('/bookings/$id/rating', {
        'stars': stars,
        'extraStar': extraStar,
        'favourite': ?favourite,
      }),
    );
  }

  Future<void> favourite(String id, bool value) async {
    final backend = _backend;
    if (backend == null) {
      update(id, (b) => b.copyWith(favourited: value));
      return;
    }
    _put(await backend.put('/bookings/$id/favourite', {'value': value}));
  }

  /// Adds an expert to the favourites, or takes them off.
  Future<void> toggleExpert(Expert expert, bool value) async {
    if (_backend == null) {
      setExpertFavourite(expert.name, value);
      return;
    }
    await ref.read(serverExpertsProvider.notifier).setFavourite(expert, value);
    await refresh();
  }

  /// Marks every visit by this expert as favourite (or not). Demo only.
  void setExpertFavourite(String expertName, bool value) {
    state = [
      for (final b in state)
        b.expert?.name == expertName ? b.copyWith(favourited: value) : b,
    ];
  }
}

/// An expert who has visited, with how often and whether they are a favourite.
class ExpertEntry {
  const ExpertEntry({
    required this.expert,
    required this.visits,
    required this.favourite,
  });

  final Expert expert;
  final int visits;
  final bool favourite;
}

/// The server's list of experts who have visited.
class ServerExperts extends Notifier<List<ExpertEntry>> {
  static const _path = '/customers/me/experts';

  @override
  List<ExpertEntry> build() {
    if (ref.watch(backendProvider) != null &&
        ref.watch(sessionProvider.select((s) => s.phone)) != null) {
      Future.microtask(refresh);
    }
    return const [];
  }

  Future<void> refresh() async {
    try {
      _apply(await ref.read(backendProvider)?.get(_path));
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  Future<void> setFavourite(Expert expert, bool value) async {
    _apply(
      await ref.read(backendProvider)!.put('$_path/${expert.id}/favourite', {
        'value': value,
      }),
    );
  }

  void _apply(Object? data) {
    if (data is! List) return;
    state = [
      for (final e in data.cast<Map<String, dynamic>>())
        ExpertEntry(
          expert: Expert.fromJson(e),
          visits: (e['visits'] as num?)?.round() ?? 0,
          favourite: e['favourite'] == true,
        ),
    ];
  }
}

final serverExpertsProvider =
    NotifierProvider<ServerExperts, List<ExpertEntry>>(ServerExperts.new);

final expertsProvider = Provider<List<ExpertEntry>>((ref) {
  if (ref.watch(backendProvider) != null) {
    return ref.watch(serverExpertsProvider);
  }
  final byName = <String, ExpertEntry>{};
  for (final b in ref.watch(bookingStoreProvider)) {
    final e = b.expert;
    if (e == null || b.status == BookingStatus.cancelled) continue;
    final prev = byName[e.name];
    byName[e.name] = ExpertEntry(
      expert: e,
      visits: (prev?.visits ?? 0) + 1,
      favourite: (prev?.favourite ?? false) || b.favourited,
    );
  }
  return byName.values.toList();
});

final bookingStoreProvider = NotifierProvider<BookingStore, List<Booking>>(
  BookingStore.new,
);

final bookingByIdProvider = Provider.family<Booking?, String>((ref, id) {
  for (final b in ref.watch(bookingStoreProvider)) {
    if (b.id == id) return b;
  }
  return null;
});
