import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../../core/utils/clock.dart';
import '../../auth/data/session.dart';
import '../domain/earnings.dart';

typedef _Json = Map<String, dynamic>;

class EarningsState {
  const EarningsState({
    required this.month,
    required this.week,
    required this.payouts,
    this.payoutAccount,
    this.hasPan = false,
    this.past = const {},
  });

  /// This month so far.
  final MonthEarnings month;

  /// Pay for each day of this week, Monday first.
  final List<int> week;
  final List<Payout> payouts;

  /// Masked UPI id or bank account, or null while none is linked.
  final String? payoutAccount;
  final bool hasPan;

  /// Earlier months loaded from the server, by how many months back.
  final Map<int, MonthEarnings> past;

  /// Share of this month's earnings that can be taken before payday.
  int get earlyLimit {
    final limit = (month.remaining(hasPan) * 0.6).floor();
    return limit < 0 ? 0 : limit - limit % 50;
  }

  EarningsState copyWith({
    MonthEarnings? month,
    List<int>? week,
    List<Payout>? payouts,
    String? payoutAccount,
    bool? hasPan,
    Map<int, MonthEarnings>? past,
  }) => EarningsState(
    month: month ?? this.month,
    week: week ?? this.week,
    payouts: payouts ?? this.payouts,
    payoutAccount: payoutAccount ?? this.payoutAccount,
    hasPan: hasPan ?? this.hasPan,
    past: past ?? this.past,
  );
}

class EarningsNotifier extends Notifier<EarningsState> {
  /// Months already being fetched.
  final _asked = <int>{};

  @override
  EarningsState build() {
    final today = ref.watch(todayProvider);
    _asked.clear();
    if (ref.watch(backendProvider) != null) {
      if (watchSignedIn(ref)) Future.microtask(refresh);
      return const EarningsState(
        month: MonthEarnings.empty,
        week: [0, 0, 0, 0, 0, 0, 0],
        payouts: [],
      );
    }
    const daily = [640, 720, 580, 810, 690, 920, 760];
    return EarningsState(
      month: const MonthEarnings(
        jobs: 14280,
        incentives: 1150,
        referral: 500,
        tips: 340,
        productCost: 120,
        cashCollected: 600,
        earlyPayout: 0,
      ),
      // Days after today have not happened yet.
      week: [for (var i = 0; i < 7; i++) i < today.weekday ? daily[i] : 0],
      payouts: [
        Payout(
          date: today.subtract(const Duration(days: 12)),
          amount: 8450,
          status: PayoutStatus.paid,
          kind: 'Weekly payout',
        ),
        Payout(
          date: today.subtract(const Duration(days: 19)),
          amount: 7920,
          status: PayoutStatus.paid,
          kind: 'Weekly payout',
        ),
        Payout(
          date: today.subtract(const Duration(days: 24)),
          amount: 1500,
          status: PayoutStatus.failed,
          kind: 'Early payout',
        ),
      ],
    );
  }

  Backend? get _backend => ref.read(backendProvider);

  static MonthEarnings _month(Object? data) {
    final json = data! as _Json;
    int whole(String key) => (json[key] as num?)?.round() ?? 0;
    return MonthEarnings(
      jobs: whole('jobs'),
      incentives: whole('incentives'),
      referral: whole('referral'),
      tips: whole('tips'),
      productCost: whole('productCost'),
      cashCollected: whole('cashCollected'),
      earlyPayout: whole('earlyPayout'),
    );
  }

  void _apply(Object? data) {
    final json = data! as _Json;
    state = EarningsState(
      month: _month(json['month']),
      week: [for (final v in json['week'] as List) (v as num).round()],
      payouts: state.payouts,
      payoutAccount: json['payoutAccount'] as String?,
      hasPan: json['hasPan'] == true,
      past: state.past,
    );
  }

  Future<void> refresh() async {
    final backend = _backend;
    if (backend == null) return;
    try {
      _apply(await backend.get('/experts/me/earnings'));
      await _loadPayouts();
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  Future<void> _loadPayouts() async {
    final list = await _backend!.get('/experts/me/payouts') as List;
    state = state.copyWith(
      payouts: [
        for (final p in list.cast<_Json>())
          Payout(
            date: DateTime.parse(p['date'] as String),
            amount: (p['amount'] as num).round(),
            status:
                PayoutStatus.values
                    .where((s) => s.name == p['status'])
                    .firstOrNull ??
                PayoutStatus.processing,
            kind: p['kind'] as String,
          ),
      ],
    );
  }

  Future<void> _loadMonth(int back) async {
    try {
      final data = await _backend!.get(
        '/experts/me/earnings',
        query: {'monthsBack': back},
      ) as _Json;
      state = state.copyWith(
        past: {...state.past, back: _month(data['month'])},
      );
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  /// Pay for a month [back] months before this one.
  MonthEarnings monthBack(int back) {
    if (back == 0) return state.month;
    if (_backend != null) {
      final loaded = state.past[back];
      if (loaded == null && _asked.add(back)) {
        Future.microtask(() => _loadMonth(back));
      }
      return loaded ?? MonthEarnings.empty;
    }
    if (back > 3) return MonthEarnings.empty;
    return MonthEarnings(
      jobs: 17900 - back * 1350,
      incentives: 1600 - back * 200,
      referral: back.isEven ? 1000 : 0,
      tips: 520 - back * 60,
      productCost: 150,
      cashCollected: 400,
      earlyPayout: back == 1 ? 2000 : 0,
    );
  }

  /// Demo only: the server credits finished jobs itself.
  void addJob(int pay) {
    final m = state.month;
    final day = ref.read(todayProvider).weekday - 1;
    state = state.copyWith(
      month: MonthEarnings(
        jobs: m.jobs + pay,
        incentives: m.incentives,
        referral: m.referral,
        tips: m.tips,
        productCost: m.productCost,
        cashCollected: m.cashCollected,
        earlyPayout: m.earlyPayout,
      ),
      week: [for (var i = 0; i < 7; i++) state.week[i] + (i == day ? pay : 0)],
    );
  }

  /// Demo only: books a shop order against the next payout.
  void addProductCost(int amount) {
    final m = state.month;
    state = state.copyWith(
      month: MonthEarnings(
        jobs: m.jobs,
        incentives: m.incentives,
        referral: m.referral,
        tips: m.tips,
        productCost: m.productCost + amount,
        cashCollected: m.cashCollected,
        earlyPayout: m.earlyPayout,
      ),
    );
  }

  /// Demo only.
  void linkAccount(String masked) =>
      state = state.copyWith(payoutAccount: masked);

  /// Sends the account to the server, which only ever returns it masked.
  Future<void> saveAccount(Map<String, dynamic> account) async {
    _apply(await _backend!.put('/experts/me/payout-account', account));
  }

  /// Demo only.
  void addPan() => state = state.copyWith(hasPan: true);

  /// Asks the server for an early payout. It checks the limit itself.
  Future<void> requestEarly(int amount) async {
    _apply(
      await _backend!.post('/experts/me/payouts/early', {
        'amount': amount,
      }, Backend.newKey()),
    );
    await _loadPayouts();
  }

  /// Demo only. False when the amount is over the limit or no account is
  /// linked.
  bool withdrawEarly(int amount) {
    if (state.payoutAccount == null ||
        amount <= 0 ||
        amount > state.earlyLimit) {
      return false;
    }
    final m = state.month;
    state = state.copyWith(
      month: MonthEarnings(
        jobs: m.jobs,
        incentives: m.incentives,
        referral: m.referral,
        tips: m.tips,
        productCost: m.productCost,
        cashCollected: m.cashCollected,
        earlyPayout: m.earlyPayout + amount,
      ),
      payouts: [
        Payout(
          date: ref.read(todayProvider),
          amount: amount,
          status: PayoutStatus.processing,
          kind: 'Early payout',
        ),
        ...state.payouts,
      ],
    );
    return true;
  }
}

final earningsProvider = NotifierProvider<EarningsNotifier, EarningsState>(
  EarningsNotifier.new,
);
