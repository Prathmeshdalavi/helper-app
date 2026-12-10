// Opens the signed-in screens against a running development backend and fails
// if one of them throws. Skipped unless LIVE_API and OTP_LOG are set; see
// live_backend_test.dart.
import 'dart:io';
import 'dart:math';

import 'package:customer_app/app/app.dart';
import 'package:customer_app/app/router/app_router.dart';
import 'package:customer_app/core/network/backend.dart';
import 'package:customer_app/features/account/data/address_store.dart';
import 'package:customer_app/features/auth/data/auth_repository.dart';
import 'package:customer_app/features/auth/data/session.dart';
import 'package:customer_app/features/auth/domain/auth_args.dart';
import 'package:customer_app/features/booking/data/booking_store.dart';
import 'package:customer_app/features/booking/domain/booking.dart';
import 'package:customer_app/features/home/presentation/home_tab_provider.dart';
import 'package:customer_app/features/services/data/catalog.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'live_support.dart';
import 'test_app.dart';

void main() {
  final url = Platform.environment['LIVE_API'];
  final log = Platform.environment['OTP_LOG'];

  testWidgets(
    'every signed-in screen opens on server data',
    (tester) async {
      // Widget tests block real requests unless told otherwise.
      HttpOverrides.global = null;
      final tokens = MemoryTokens();
      final container = ProviderContainer(
        overrides: [
          backendProvider.overrideWithValue(liveBackend(url!, tokens)),
        ],
      );
      late String bookingId;
      // A new customer with one paid booking, set up outside the fake clock.
      await tester.runAsync(() async {
        container.listen(sessionProvider, (_, _) {});
        container.listen(addressProvider, (_, _) {});
        container.listen(bookingStoreProvider, (_, _) {});
        final phone = '7${100000000 + Random().nextInt(899999999)}';
        await container.read(authRepositoryProvider).sendOtp(phone);
        await container
            .read(sessionProvider.notifier)
            .verifyOtp(
              AuthArgs(phone: phone, name: 'Screen Tester', isNewUser: true),
              await otpFor(log!, phone),
            );
        await container
            .read(addressProvider.notifier)
            .add(
              label: 'Home',
              line1: '12 Lake View',
              line2: 'Bengaluru',
              at: (latitude: 19.033, longitude: 73.0297),
            );
        final backend = container.read(backendProvider)!;
        final topUp = await backend.post('/wallet/topups', {
          'amount': 1000,
          'payment': {'method': 'UPI', 'upiApp': 'gpay'},
        }, Backend.newKey()) as Map<String, dynamic>;
        await backend.post('/payments/${topUp['id']}/sandbox-complete', {
          'success': true,
        });
        final day = DateTime.now().add(const Duration(days: 2));
        final slots = await backend.get(
          '/booking/availability',
          query: {'date': day.toIso8601String().substring(0, 10)},
        ) as Map<String, dynamic>;
        final slot = (slots['slots'] as List).first as Map<String, dynamic>;
        final booking = await container
            .read(bookingStoreProvider.notifier)
            .checkout(
              BookingDraft(
                serviceTitle: 'Cooking',
                start: DateTime.parse(slot['startAt'] as String).toLocal(),
                minutes: 60,
                price: 0,
                originalPrice: 0,
              ),
              const PaymentMethod('wallet', 'Wallet'),
            );
        bookingId = booking!.id;
      });

      Future<void> settle() async {
        for (var i = 0; i < 15; i++) {
          await tester.runAsync(
            () => Future<void>.delayed(const Duration(milliseconds: 60)),
          );
          await tester.pump(const Duration(milliseconds: 100));
        }
      }

      final problems = <String>[];
      void check(String where) {
        final thrown = tester.takeException();
        if (thrown != null) problems.add('$where: $thrown');
        final failed = container.read(loadErrorProvider);
        if (failed != null) problems.add('$where: ${failed.message}');
      }

      await tester.runAsync(loadAppFont);
      tester.view.physicalSize = const Size(1170, 2532);
      tester.view.devicePixelRatio = 3;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const CustomerApp(),
        ),
      );
      // The splash restores the stored session and goes home.
      await tester.pump(const Duration(seconds: 3));
      await settle();
      check('home');

      for (var tab = 0; tab < 4; tab++) {
        container.read(homeTabProvider.notifier).show(tab);
        await settle();
        check('tab $tab');
      }
      container.read(homeTabProvider.notifier).show(0);
      await settle();

      final router = container.read(routerProvider);
      expect(router.state.uri.path, '/home');
      final service = container.read(catalogProvider).categories.first.id;
      for (final route in [
        '/wallet',
        '/search',
        '/explore',
        '/help',
        '/support',
        '/experts',
        '/favourites',
        '/manage-account',
        '/schedule',
        '/instant',
        '/service/$service',
        '/booking/$bookingId',
      ]) {
        router.push(route);
        await settle();
        check(route);
        router.pop();
        await settle();
        check('back from $route');
      }

      // Stop the app's timers before the test ends.
      await tester.pumpWidget(const SizedBox());
      container.dispose();
      await tester.pump(const Duration(minutes: 2));
      expect(problems, isEmpty, reason: problems.join('\n'));
    },
    skip: url == null || log == null,
    timeout: const Timeout(Duration(minutes: 4)),
  );
}
