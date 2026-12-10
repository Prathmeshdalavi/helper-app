import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:worker_app/app/app.dart';
import 'package:worker_app/app/router/routes.dart';
import 'package:worker_app/core/config/remote_config.dart';
import 'package:worker_app/core/media/photo_picker.dart';
import 'package:worker_app/core/network/backend.dart';
import 'package:worker_app/features/auth/data/session.dart';
import 'package:worker_app/features/jobs/presentation/visit_safety.dart';
import 'package:worker_app/features/onboarding/data/kyc_store.dart';
import 'package:worker_app/features/onboarding/domain/kyc.dart';
import 'package:worker_app/features/profile/presentation/privacy_screens.dart';
import 'package:worker_app/shared/widgets/ui.dart';

import 'live_support.dart';
import 'server_double.dart';
import 'test_app.dart';

ProviderContainer _served(
  FakeServer server, {
  MemoryTokens? tokens,
  bool signedIn = true,
  List<Override> extra = const [],
}) {
  final dio = Dio(BaseOptions(baseUrl: 'http://server'))
    ..httpClientAdapter = server;
  final c = ProviderContainer(
    overrides: [
      backendProvider.overrideWithValue(Backend(dio, tokens ?? MemoryTokens())),
      ...extra,
    ],
  );
  if (signedIn) {
    c
        .read(sessionProvider.notifier)
        .signIn(phone: '9876543210', name: 'Lakshmi Pawar', area: 'Thane');
  }
  return c;
}

Future<void> _openFrom(
  WidgetTester tester,
  ProviderContainer c,
  Future<void> Function(BuildContext) open,
) async {
  await tester.pumpWidget(
    UncontrolledProviderScope(
      container: c,
      child: MaterialApp(
        home: Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () => open(context),
              child: const Text('open'),
            ),
          ),
        ),
      ),
    ),
  );
  await tester.tap(find.text('open'));
  await pumpFor(tester, 400);
}

void main() {
  testWidgets('with a server no referral reward is promised', (tester) async {
    final c = _served(FakeServer({}));
    await pumpApp(tester, Routes.home, container: c);
    await pumpFor(tester, 600);
    expect(find.textContaining('₹5,000'), findsNothing);
    expect(find.textContaining('Insurance and one-tap'), findsNothing);
  });

  group('app state', () {
    Future<void> pumpWhole(WidgetTester tester, ProviderContainer c) async {
      await tester.pumpWidget(
        UncontrolledProviderScope(container: c, child: const WorkerApp()),
      );
      await pumpFor(tester, 2500);
    }

    testWidgets('maintenance stops new work and says how to get help', (
      tester,
    ) async {
      final c = _served(
        FakeServer({
          'GET /app/config': (
            200,
            {'maintenance': true, 'emergencyContact': '1800-000-000'},
          ),
        }),
      );
      addTearDown(c.dispose);
      await pumpWhole(tester, c);
      expect(find.text('We are making HerCare better'), findsOneWidget);
      expect(find.textContaining('1800-000-000'), findsOneWidget);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('losing the network is shown, and the app keeps going', (
      tester,
    ) async {
      final server = FakeServer({'GET /app/config': (0, null)});
      final c = _served(server);
      addTearDown(c.dispose);
      await pumpWhole(tester, c);
      expect(find.textContaining("You're offline"), findsOneWidget);
      server.answers['GET /app/config'] = (200, {'maintenance': false});
      await pumpFor(tester, 6000);
      expect(find.textContaining("You're offline"), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('new terms are asked for once and recorded', (tester) async {
      final server = FakeServer({
        'GET /app/config': (
          200,
          {'termsVersion': '2027-01', 'privacyVersion': '2027-02'},
        ),
        'GET /safety/consents': (200, <Object>[]),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await pumpWhole(tester, c);
      expect(find.text('Please review our updated terms'), findsOneWidget);
      server.answers['GET /safety/consents'] = (
        200,
        [
          {'document': 'terms', 'version': '2027-01'},
          {'document': 'privacy', 'version': '2027-02'},
        ],
      );
      await tester.tap(find.text('I agree'));
      await pumpFor(tester, 600);
      expect(find.text('Please review our updated terms'), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('restart', () {
    final profile = jsonEncode({
      'phone': '+919876543210',
      'name': 'Lakshmi Pawar',
      'expertId': 'e1',
    });

    test('a restart without a network keeps the expert signed in', () async {
      final tokens = MemoryTokens()
        ..refresh = 'r'
        ..profile = profile;
      final c = _served(
        FakeServer({'GET /experts/me': (0, null)}),
        tokens: tokens,
        signedIn: false,
      );
      addTearDown(c.dispose);
      expect(await c.read(sessionProvider.notifier).restore(), isTrue);
      expect(c.read(sessionProvider).firstName, 'Lakshmi');
    });

    test('a refused session is not kept', () async {
      final tokens = MemoryTokens()
        ..refresh = 'r'
        ..profile = profile;
      final c = _served(
        FakeServer({
          'GET /experts/me': (401, {'code': 'UNAUTHORIZED', 'message': 'No'}),
          'POST /auth/refresh': (
            401,
            {'code': 'UNAUTHORIZED', 'message': 'No'},
          ),
        }),
        tokens: tokens,
        signedIn: false,
      );
      addTearDown(c.dispose);
      expect(await c.read(sessionProvider.notifier).restore(), isFalse);
      expect(c.read(sessionProvider).signedIn, isFalse);
    });
  });

  test('feature flags follow the server and default sensibly', () {
    final config = RemoteConfig.fromJson({
      'featureFlags': 'chat=off, visit-sharing=on',
      'safetyCheckInMinutes': 30,
    });
    expect(config.flag('chat'), isFalse);
    expect(config.flag('visit-sharing'), isTrue);
    expect(config.flag('safety-check-prompts', fallback: false), isFalse);
    expect(config.safetyCheckInMinutes, 30);
    expect(const RemoteConfig().safetyCheckInMinutes, isNull);
  });

  group('job safety', () {
    testWidgets('chat shows messages and sends what is typed', (tester) async {
      final server = FakeServer({
        'GET /chat/j1/messages': (
          200,
          [
            {'id': 1, 'mine': false, 'body': 'Please come up', 'sentAt': 'x'},
          ],
        ),
        'POST /chat/j1/messages': (200, {'id': 2}),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(
        tester,
        c,
        (context) => showAppSheet<void>(
          context,
          builder: (_) => const ChatSheet(bookingId: 'j1'),
        ),
      );
      expect(find.text('Please come up'), findsOneWidget);
      await tester.enterText(find.byType(TextField), 'On my way up');
      await tester.tap(find.byIcon(Icons.send_rounded));
      await pumpFor(tester, 400);
      expect(
        (server.bodies['POST /chat/j1/messages']! as Map)['body'],
        'On my way up',
      );
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('the chat sheet does not overflow when the keyboard is open', (
      tester,
    ) async {
      tester.view.physicalSize = const Size(1080, 1700);
      tester.view.devicePixelRatio = 2.625;
      tester.view.viewInsets = const FakeViewPadding(bottom: 900);
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetViewInsets);
      final server = FakeServer({'GET /chat/j1/messages': (200, <Object>[])});
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(
        tester,
        c,
        (context) => showAppSheet<void>(
          context,
          builder: (_) => const ChatSheet(bookingId: 'j1'),
        ),
      );
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('a customer can be blocked with a reason', (tester) async {
      final server = FakeServer({
        'POST /safety/bookings/j1/block': (200, null),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, (context) => confirmBlock(context, 'j1'));
      await tester.enterText(find.byType(TextField), 'Rude to me');
      await tester.tap(find.text('Block'));
      await pumpFor(tester, 400);
      expect(
        (server.bodies['POST /safety/bookings/j1/block']! as Map)['reason'],
        'Rude to me',
      );
    });

    testWidgets('no-show evidence is uploaded as a photo, up to three', (
      tester,
    ) async {
      final server = FakeServer({
        'POST /experts/me/jobs/j1/customer-no-show/photos': (200, null),
      });
      final c = _served(
        server,
        extra: [
          photoPickerProvider.overrideWithValue(
            () async => (bytes: Uint8List.fromList([1, 2, 3]), name: 'a.jpg'),
          ),
        ],
      );
      addTearDown(c.dispose);
      await _openFrom(tester, c, (context) => offerNoShowPhotos(context, 'j1'));
      await tester.tap(find.text('Take photo'));
      await pumpFor(tester, 400);
      await tester.tap(find.text('Done'));
      await pumpFor(tester, 400);
      expect(
        server.calls.where(
          (c) => c == 'POST /experts/me/jobs/j1/customer-no-show/photos',
        ),
        hasLength(1),
      );
      expect(
        server.bodies['POST /experts/me/jobs/j1/customer-no-show/photos'],
        isA<FormData>(),
      );
    });

    testWidgets('the safety question is asked only when the server says so', (
      tester,
    ) async {
      final server = FakeServer({
        'GET /app/config': (200, {'safetyCheckInMinutes': 1}),
        'POST /safety/bookings/j1/check-in': (200, null),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await tester.runAsync(() => c.read(remoteConfigProvider.future));
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: c,
          child: const MaterialApp(
            home: Scaffold(body: SafetyCheckInPrompt(bookingId: 'j1')),
          ),
        ),
      );
      await tester.pump(const Duration(seconds: 30));
      expect(find.text('Are you safe?'), findsNothing);
      await tester.pump(const Duration(seconds: 31));
      await tester.pump();
      expect(find.text('Are you safe?'), findsOneWidget);
      await tester.tap(find.text('I need help'));
      await pumpFor(tester, 400);
      expect(
        (server.bodies['POST /safety/bookings/j1/check-in']! as Map)['safe'],
        false,
      );
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('nothing is asked while the server has the prompts off', (
      tester,
    ) async {
      final server = FakeServer({
        'GET /app/config': (200, {'safetyCheckInMinutes': null}),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await tester.runAsync(() => c.read(remoteConfigProvider.future));
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: c,
          child: const MaterialApp(
            home: Scaffold(body: SafetyCheckInPrompt(bookingId: 'j1')),
          ),
        ),
      );
      await tester.pump(const Duration(minutes: 10));
      expect(find.text('Are you safe?'), findsNothing);
    });
  });

  group('your data', () {
    testWidgets('unpaid earnings block deletion and no code is sent', (
      tester,
    ) async {
      final server = FakeServer({
        'GET /users/me/deletion': (
          200,
          {
            'blockers': ['UNPAID_EARNINGS'],
          },
        ),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, showYourData);
      await tester.tap(find.text('Check if I can delete'));
      await pumpFor(tester, 400);
      expect(find.textContaining('not paid out yet'), findsOneWidget);
      expect(find.text('Send me a code'), findsNothing);
    });

    testWidgets('deleting needs the code sent to the account number', (
      tester,
    ) async {
      final server = FakeServer({
        'GET /users/me/deletion': (200, {'blockers': <String>[]}),
        'POST /auth/send-otp': (200, null),
        'POST /users/me/deletion': (200, {'deleted': true}),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, showYourData);
      await tester.tap(find.text('Check if I can delete'));
      await pumpFor(tester, 400);
      await tester.tap(find.text('Send me a code'));
      await pumpFor(tester, 400);
      expect(
        (server.bodies['POST /auth/send-otp']! as Map)['phone'],
        '9876543210',
      );
      await tester.enterText(find.byType(TextField), '123456');
      await tester.tap(find.text('Confirm deletion'));
      await pumpFor(tester, 400);
      expect(
        (server.bodies['POST /users/me/deletion']! as Map)['otp'],
        '123456',
      );
      expect(c.read(sessionProvider).signedIn, isFalse);
    });

    testWidgets('the data export is shown', (tester) async {
      final server = FakeServer({
        'GET /users/me/export': (
          200,
          {
            'profile': {'name': 'Lakshmi Pawar'},
          },
        ),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, showYourData);
      await tester.tap(find.text('Get my data'));
      await pumpFor(tester, 400);
      expect(find.textContaining('Lakshmi Pawar'), findsOneWidget);
    });

    testWidgets('blocked customers can be unblocked', (tester) async {
      final server = FakeServer({
        'GET /safety/blocks': (
          200,
          [
            {'userId': 'u9', 'name': 'Asha'},
          ],
        ),
        'DELETE /safety/blocks/u9': (200, null),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, showBlockedCustomers);
      expect(find.text('Asha'), findsOneWidget);
      server.answers['GET /safety/blocks'] = (200, <Object>[]);
      await tester.tap(find.text('Unblock'));
      await pumpFor(tester, 400);
      expect(server.calls, contains('DELETE /safety/blocks/u9'));
      expect(find.text('You have not blocked anyone.'), findsOneWidget);
    });

    testWidgets(
      'a refused document says why, and the note goes once it is sent again',
      (tester) async {
        final server = FakeServer({
          'GET /experts/me': (
            200,
            {
              'documents': {
                'aadhaar': 'missing',
                'pan': 'missing',
                'photo': 'verified',
                'police': 'inReview',
              },
              'documentNotes': {'aadhaar': 'Photo is blurry'},
            },
          ),
          'POST /experts/me/documents/aadhaar': (
            200,
            {
              'aadhaar': 'inReview',
              'pan': 'missing',
              'photo': 'verified',
              'police': 'inReview',
            },
          ),
        });
        final c = _served(server);
        addTearDown(c.dispose);
        await tester.runAsync(c.read(kycProvider.notifier).refresh);
        await pumpApp(tester, Routes.documents, container: c);
        await pumpFor(tester, 400);
        expect(
          find.text('Not accepted: Photo is blurry. Please send it again.'),
          findsOneWidget,
        );
        await tester.runAsync(
          () => c.read(kycProvider.notifier).send(KycDoc.aadhaar, (
            bytes: Uint8List.fromList([1, 2, 3]),
            name: 'a.jpg',
          )),
        );
        await pumpFor(tester, 400);
        expect(find.textContaining('Not accepted'), findsNothing);
      },
    );
  });
}
