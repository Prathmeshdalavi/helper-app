// Opens every signed-in screen against a running development backend and
// fails if one of them throws. Skipped unless LIVE_API, OTP_LOG and
// ADMIN_PHONE are set; see live_backend_test.dart.
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:worker_app/app/app.dart';
import 'package:worker_app/app/router/app_router.dart';
import 'package:worker_app/core/network/backend.dart';
import 'package:worker_app/features/auth/data/auth_repository.dart';
import 'package:worker_app/features/auth/data/session.dart';
import 'package:worker_app/features/home/presentation/home_tab_provider.dart';
import 'package:worker_app/features/jobs/data/work_store.dart';
import 'package:worker_app/features/onboarding/data/kyc_store.dart';
import 'package:worker_app/features/onboarding/domain/kyc.dart';
import 'package:worker_app/features/shifts/data/shift_store.dart';

import 'live_support.dart';
import 'test_app.dart';

const _routes = [
  '/payouts',
  '/early-payout',
  '/rate-card',
  '/bank',
  '/level',
  '/performance',
  '/attendance',
  '/leave',
  '/emergency-logout',
  '/overtime',
  '/insurance/health',
  '/insurance/accident',
  '/hospitals',
  '/coins',
  '/store',
  '/training',
  '/help',
  '/language',
  '/documents',
  '/job',
];

void main() {
  final url = Platform.environment['LIVE_API'];
  final log = Platform.environment['OTP_LOG'];
  final adminPhone = Platform.environment['ADMIN_PHONE'];
  final ready = url != null && log != null && adminPhone != null;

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
      // A new, verified expert, signed up outside the fake clock.
      await tester.runAsync(() async {
        final admin = liveBackend(url, MemoryTokens());
        await admin.post('/auth/send-otp', {'phone': adminPhone});
        await admin.saveTokens(
          await admin.post('/auth/admin/verify-otp', {
            'phone': adminPhone,
            'otp': await otpFor(log!, adminPhone!),
          }) as Map<String, dynamic>,
        );
        final phone = '7${100000000 + Random().nextInt(899999999)}';
        await container.read(authRepositoryProvider).sendOtp(phone);
        final session = container.read(sessionProvider.notifier);
        await session.verifyOtp(phone, await otpFor(log, phone));
        await session.setProfile(
          name: 'Screen Expert',
          area: 'Koramangala',
          skills: ['mopping'],
        );
        for (final doc in [KycDoc.aadhaar, KycDoc.photo, KycDoc.police]) {
          await container.read(kycProvider.notifier).send(doc, (
            bytes: Uint8List.fromList([137, 80, 78, 71, 13, 10, 26, 10, 1]),
            name: 'p.png',
          ));
          await admin.put('/admin/kyc/${tokens.userId}/${doc.name}', {
            'status': 'verified',
          });
        }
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

      await loadAppFont(tester);
      tester.view.physicalSize = const Size(1170, 2532);
      tester.view.devicePixelRatio = 3;
      addTearDown(tester.view.reset);
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const WorkerApp(),
        ),
      );
      // The splash restores the stored session and goes home.
      await tester.pump(const Duration(seconds: 2));
      await settle();
      expect(find.text('Hi, Screen'), findsOneWidget);
      check('home');

      await tester.runAsync(
        () => container.read(workProvider.notifier).setOnline(true),
      );
      await settle();
      check('online');

      for (final tab in HomeTabId.values) {
        container.read(homeTabProvider.notifier).show(tab);
        await settle();
        check('tab ${tab.name}');
      }
      container.read(homeTabProvider.notifier).show(HomeTabId.home);

      final router = container.read(routerProvider);
      for (final route in _routes) {
        router.push(route);
        await settle();
        check(route);
        if (route == '/overtime' || route == '/attendance') {
          await tester.runAsync(
            () => container.read(shiftProvider.notifier).refresh(),
          );
        }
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
    skip: !ready,
    timeout: const Timeout(Duration(minutes: 4)),
  );
}
