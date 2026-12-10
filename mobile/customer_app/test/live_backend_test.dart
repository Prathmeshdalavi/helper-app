// Drives the app's data layer against a running development backend.
// Skipped unless LIVE_API and OTP_LOG (the backend's console log) are set:
//   $env:LIVE_API="http://localhost:8080/api/v1"; $env:OTP_LOG="server.log"
//   flutter test test/live_backend_test.dart
import 'dart:io';
import 'dart:math';

import 'package:customer_app/core/network/backend.dart';
import 'package:customer_app/features/account/data/address_store.dart';
import 'package:customer_app/features/account/data/wallet_store.dart';
import 'package:customer_app/features/auth/data/auth_repository.dart';
import 'package:customer_app/features/auth/data/session.dart';
import 'package:customer_app/features/auth/domain/auth_args.dart';
import 'package:customer_app/features/booking/data/booking_store.dart';
import 'package:customer_app/features/booking/domain/booking.dart';
import 'package:customer_app/features/services/data/catalog.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'live_support.dart';

void main() {
  final url = Platform.environment['LIVE_API'];
  final log = Platform.environment['OTP_LOG'];

  test(
    'a new customer signs up, books, pays, cancels and signs out',
    () async {
      final tokens = MemoryTokens();
      final container = ProviderContainer(
        overrides: [
          backendProvider.overrideWithValue(liveBackend(url!, tokens)),
        ],
      );
      addTearDown(container.dispose);
      final read = container.read;
      // Keep the stores alive, as the screens would.
      for (final p in [
        sessionProvider,
        addressProvider,
        walletProvider,
        bookingStoreProvider,
        serverExpertsProvider,
        catalogProvider,
        loadErrorProvider,
      ]) {
        container.listen(p, (_, _) {});
      }

      final phone = '7${100000000 + Random().nextInt(899999999)}';
      final auth = read(authRepositoryProvider);
      expect((await auth.lookup(phone)).registered, isFalse);
      await auth.sendOtp(phone);
      await read(sessionProvider.notifier).verifyOtp(
        AuthArgs(phone: phone, name: 'Live Tester', isNewUser: true),
        await otpFor(log!, phone),
      );
      expect(read(sessionProvider).name, 'Live Tester');
      expect(read(sessionProvider).phone, phone);

      await read(catalogProvider.notifier).refresh();
      expect(read(catalogProvider).categories, isNotEmpty);
      expect(read(catalogProvider).faq, isNotEmpty);

      await read(sessionProvider.notifier).updateProfile(gender: 'Female');
      expect(read(sessionProvider).gender, 'Female');

      await read(addressProvider.notifier).add(
        label: 'Home',
        line1: '12 Lake View',
        line2: 'Koramangala, Bengaluru',
        // Inside the seeded Navi Mumbai zone: a booking needs a located one.
        at: (latitude: 19.033, longitude: 73.0297),
      );
      expect(read(addressProvider).selected.id, isNotEmpty);

      final backend = read(backendProvider)!;
      final added = await read(walletProvider.notifier)
          .addMoney(backend, 1000, {'method': 'UPI', 'upiApp': 'gpay'});
      expect(added, isTrue);
      expect(read(walletProvider).balance, 1050);

      final tomorrow = DateTime.now().add(const Duration(days: 2));
      final day = await backend.get(
        '/booking/availability',
        query: {'date': tomorrow.toIso8601String().substring(0, 10)},
      ) as Map<String, dynamic>;
      final slot = (day['slots'] as List).first as Map<String, dynamic>;
      final duration = (day['durations'] as List)[1] as Map<String, dynamic>;
      final draft = BookingDraft(
        serviceTitle: 'Cooking',
        start: DateTime.parse(slot['startAt'] as String).toLocal(),
        minutes: duration['minutes'] as int,
        price: ((duration['price'] as num) + (slot['extra'] as num)).round(),
        originalPrice: 0,
      );
      final booking = await read(bookingStoreProvider.notifier)
          .checkout(draft, const PaymentMethod('wallet', 'Wallet'));
      expect(booking, isNotNull);
      expect(booking!.status, BookingStatus.confirmed);
      expect(booking.checkInOtp, hasLength(4));
      expect(booking.draft.price, draft.price);
      expect(
        read(walletProvider).balance,
        closeTo(1050 - booking.bill.total, 0.01),
      );

      await read(bookingStoreProvider.notifier).refresh();
      expect(read(bookingStoreProvider).map((b) => b.id), contains(booking.id));
      await read(bookingStoreProvider.notifier).cancel(booking.id);
      expect(read(bookingStoreProvider).first.status, BookingStatus.cancelled);
      expect(read(walletProvider).balance, closeTo(1050, 0.01));

      // A typed UPI id goes through the sandbox gateway.
      final second = await read(bookingStoreProvider.notifier).checkout(
        BookingDraft(
          serviceTitle: 'Cleaning',
          start: draft.start,
          minutes: draft.minutes,
          price: draft.price,
          originalPrice: 0,
        ),
        const PaymentMethod('upi:tester@okbank', 'UPI'),
      );
      expect(second, isNotNull);
      await read(bookingStoreProvider.notifier).cancel(second!.id);

      // An expired access token is refreshed without signing out.
      tokens.access = 'expired';
      await read(walletProvider.notifier).refresh();
      expect(tokens.access, isNot('expired'));
      expect(read(sessionProvider).signedIn, isTrue);

      expect(read(loadErrorProvider)?.message, isNull);
      read(sessionProvider.notifier).signOut();
      expect(read(sessionProvider).signedIn, isFalse);
    },
    skip: url == null || log == null ? 'Needs a running backend' : false,
    timeout: const Timeout(Duration(minutes: 2)),
  );
}
