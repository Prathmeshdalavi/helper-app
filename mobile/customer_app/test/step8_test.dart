import 'dart:convert';
import 'dart:typed_data';

import 'package:customer_app/app/app.dart';
import 'package:customer_app/app/router/routes.dart';
import 'package:customer_app/core/config/remote_config.dart';
import 'package:customer_app/core/media/photo_picker.dart';
import 'package:customer_app/core/network/backend.dart';
import 'package:customer_app/features/account/data/address_store.dart';
import 'package:customer_app/features/account/presentation/privacy_screens.dart';
import 'package:customer_app/features/auth/data/session.dart';
import 'package:customer_app/features/booking/data/booking_store.dart';
import 'package:customer_app/features/booking/domain/booking.dart';
import 'package:customer_app/features/booking/presentation/visit_safety.dart';
import 'package:customer_app/shared/widgets/premium.dart';
import 'package:dio/dio.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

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
        .signIn(name: 'Asha Rao', phone: '9876543210');
  }
  return c;
}

const _spring = {
  'code': 'SPRING',
  'title': '10% off a booking',
  'detail': 'Enter code SPRING at checkout.',
  'badge': '10% off',
  'automatic': false,
};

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
  group('promotions come only from the server', () {
    testWidgets('no offer from the server, so no promotional claim', (
      tester,
    ) async {
      final c = _served(FakeServer({'GET /offers': (200, <Object>[])}));
      await pumpApp(tester, Routes.home, container: c);
      await pumpFor(tester, 600);
      for (final claim in [
        '20% off',
        'HERCARE20',
        'Refer & earn ₹200',
        'save up to 25%',
        'Insured\nvisits',
      ]) {
        expect(find.textContaining(claim), findsNothing, reason: claim);
      }
    });

    testWidgets('a valid server offer is shown, in the server words', (
      tester,
    ) async {
      final c = _served(
        FakeServer({
          'GET /offers': (200, [_spring]),
        }),
      );
      await pumpApp(tester, Routes.home, container: c);
      await pumpFor(tester, 600);
      expect(find.text('10% off'), findsOneWidget);
      expect(find.text('10% off a booking'), findsOneWidget);
      expect(find.text('Use code SPRING'), findsOneWidget);
      expect(find.textContaining('20%'), findsNothing);
    });

    testWidgets('the wallet bonus is the server one, or none', (tester) async {
      Future<void> pump(Map<String, Object?> wallet) async {
        final c = _served(
          FakeServer({
            'GET /wallet': (
              200,
              {'cash': 0, 'bonus': 0, 'entries': [], ...wallet},
            ),
          }),
        );
        await pumpApp(tester, Routes.wallet, container: c);
        await pumpFor(tester, 600);
      }

      await pump({'bonusThreshold': 1000, 'bonusPercent': 10});
      expect(
        find.textContaining('Add ₹1000 or more and get 10% extra'),
        findsOneWidget,
      );
      await pump({'bonusThreshold': 0, 'bonusPercent': 0});
      expect(find.textContaining('extra as bonus'), findsNothing);
    });
  });

  testWidgets('an address without a location asks for one and cannot be paid', (
    tester,
  ) async {
    final server = FakeServer({
      'GET /users/me/addresses': (
        200,
        [
          {
            'id': 'a1',
            'label': 'Home',
            'line1': '12 Lake View',
            'line2': 'Bengaluru',
            'selected': true,
          },
        ],
      ),
      'POST /bookings/quote': (
        409,
        {
          'code': 'SLOT_UNAVAILABLE',
          'message': 'Add your location to this address to book',
        },
      ),
    });
    final c = _served(server);
    c
        .read(draftProvider.notifier)
        .set(
          BookingDraft(
            serviceTitle: 'Cleaning',
            start: DateTime.now(),
            minutes: 60,
            price: 99,
            originalPrice: 278,
            instant: true,
          ),
        );
    c.read(addressProvider.notifier).refresh();
    await pumpApp(tester, Routes.checkout, container: c);
    await pumpFor(tester, 400);

    expect(find.text('Add location'), findsOneWidget);
    await tester.tap(find.text('Pay now'));
    await pumpFor(tester, 400);
    expect(server.calls, isNot(contains('POST /bookings')));
  });

  group('app state', () {
    Future<void> pumpWhole(WidgetTester tester, ProviderContainer c) async {
      await tester.pumpWidget(
        UncontrolledProviderScope(container: c, child: const CustomerApp()),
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

      // The network comes back: the strip goes and settings are read again.
      server.answers['GET /app/config'] = (200, {'newBookingsEnabled': true});
      await pumpFor(tester, 6000);
      expect(find.textContaining("You're offline"), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('new terms are asked for once and recorded', (tester) async {
      final server = FakeServer({
        'GET /app/config': (
          200,
          {'termsVersion': '2027-01', 'privacyVersion': ''},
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
        ],
      );
      await tester.tap(find.text('I agree'));
      await pumpFor(tester, 600);
      expect(jsonDecode(jsonEncode(server.bodies['POST /safety/consents'])), {
        'document': 'terms',
        'version': '2027-01',
      });
      expect(find.text('Please review our updated terms'), findsNothing);
      await tester.pumpWidget(const SizedBox());
    });
  });

  group('restart', () {
    test('a restart without a network keeps the person signed in', () async {
      final tokens = MemoryTokens()
        ..refresh = 'r'
        ..profile = jsonEncode({'name': 'Asha Rao', 'phone': '+919876543210'});
      final c = _served(
        FakeServer({'GET /users/me': (0, null)}),
        tokens: tokens,
        signedIn: false,
      );
      addTearDown(c.dispose);
      expect(c.read(sessionProvider).signedIn, isFalse);
      expect(await c.read(sessionProvider.notifier).restore(), isTrue);
      expect(c.read(sessionProvider).firstName, 'Asha');
    });

    test('a refused session is not kept', () async {
      final tokens = MemoryTokens()
        ..refresh = 'r'
        ..profile = jsonEncode({'name': 'Asha Rao', 'phone': '+919876543210'});
      final c = _served(
        FakeServer({
          'GET /users/me': (401, {'code': 'UNAUTHORIZED', 'message': 'No'}),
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
      'featureFlags': 'chat=off, visit-sharing=on,tips',
    });
    expect(config.flag('chat'), isFalse);
    expect(config.flag('visit-sharing'), isTrue);
    expect(config.flag('safety-check-prompts', fallback: false), isFalse);
    expect(config.flag('anything'), isTrue);
    expect(const RemoteConfig().safetyCheckInMinutes, isNull);
  });

  group('visit safety', () {
    testWidgets('chat shows messages and sends what is typed', (tester) async {
      final server = FakeServer({
        'GET /chat/b1/messages': (
          200,
          [
            {'id': 1, 'mine': false, 'body': 'On my way', 'sentAt': 'x'},
          ],
        ),
        'POST /chat/b1/messages': (200, {'id': 2}),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(
        tester,
        c,
        (context) => showPremiumSheet<void>(
          context,
          builder: (_) => const ChatSheet(bookingId: 'b1'),
        ),
      );
      expect(find.text('On my way'), findsOneWidget);
      await tester.enterText(find.byType(TextField), 'Ring the bell');
      await tester.tap(find.byIcon(Icons.send_rounded));
      await pumpFor(tester, 400);
      expect(
        (server.bodies['POST /chat/b1/messages']! as Map)['body'],
        'Ring the bell',
      );
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('chat is not offered when the server has switched it off', (
      tester,
    ) async {
      final server = FakeServer({
        'GET /app/config': (200, {'featureFlags': 'chat=off'}),
        'GET /chat/b1/messages': (200, <Object>[]),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await tester.runAsync(() => c.read(remoteConfigProvider.future));
      await _openFrom(
        tester,
        c,
        (context) => showPremiumSheet<void>(
          context,
          builder: (_) => const ChatSheet(bookingId: 'b1'),
        ),
      );
      expect(find.text('Chat is switched off for now.'), findsOneWidget);
      expect(find.byIcon(Icons.send_rounded), findsNothing);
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
      final server = FakeServer({'GET /chat/b1/messages': (200, <Object>[])});
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(
        tester,
        c,
        (context) => showPremiumSheet<void>(
          context,
          builder: (_) => const ChatSheet(bookingId: 'b1'),
        ),
      );
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('a sharing code is made once and can be stopped', (
      tester,
    ) async {
      final server = FakeServer({
        'POST /safety/bookings/b1/share': (
          200,
          {'token': 'abc123', 'expiresAt': '2027-01-01T10:00:00Z'},
        ),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(
        tester,
        c,
        (context) => showPremiumSheet<void>(
          context,
          builder: (_) => const ShareVisitSheet(bookingId: 'b1'),
        ),
      );
      await tester.tap(find.text('Create a sharing code'));
      await pumpFor(tester, 400);
      expect(find.text('abc123'), findsOneWidget);
      await tester.tap(find.text('Stop sharing'));
      await pumpFor(tester, 400);
      expect(server.calls, contains('DELETE /safety/bookings/b1/share'));
      expect(find.text('abc123'), findsNothing);
    });
  });

  group('visit safety, more', () {
    testWidgets('an expert can be blocked with a reason', (tester) async {
      final server = FakeServer({
        'POST /safety/bookings/b1/block': (200, null),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, (context) => confirmBlock(context, 'b1'));
      await tester.enterText(find.byType(TextField), 'Rude');
      await tester.tap(find.text('Block'));
      await pumpFor(tester, 400);
      expect(
        (server.bodies['POST /safety/bookings/b1/block']! as Map)['reason'],
        'Rude',
      );
    });

    testWidgets('no-show evidence is uploaded as a photo', (tester) async {
      final server = FakeServer({
        'POST /bookings/b1/worker-no-show/photos': (200, null),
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
      await _openFrom(tester, c, (context) => offerNoShowPhotos(context, 'b1'));
      await tester.tap(find.text('Take photo'));
      await pumpFor(tester, 400);
      await tester.tap(find.text('Done'));
      await pumpFor(tester, 400);
      expect(
        server.bodies['POST /bookings/b1/worker-no-show/photos'],
        isA<FormData>(),
      );
    });

    testWidgets('the safety question is asked only when the server says so', (
      tester,
    ) async {
      final server = FakeServer({
        'GET /app/config': (200, {'safetyCheckInMinutes': 1}),
        'POST /safety/bookings/b1/check-in': (200, null),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await tester.runAsync(() => c.read(remoteConfigProvider.future));
      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: c,
          child: const MaterialApp(
            home: Scaffold(body: SafetyCheckInPrompt(bookingId: 'b1')),
          ),
        ),
      );
      await tester.pump(const Duration(seconds: 30));
      expect(find.text('Are you safe?'), findsNothing);
      await tester.pump(const Duration(seconds: 31));
      await tester.pump();
      expect(find.text('Are you safe?'), findsOneWidget);
      await tester.tap(find.text('I am safe'));
      await pumpFor(tester, 400);
      expect(
        (server.bodies['POST /safety/bookings/b1/check-in']! as Map)['safe'],
        true,
      );
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets('blocked experts can be unblocked', (tester) async {
      final server = FakeServer({
        'GET /safety/blocks': (
          200,
          [
            {'userId': 'u9', 'name': 'Meena'},
          ],
        ),
        'DELETE /safety/blocks/u9': (200, null),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, showBlockedExperts);
      expect(find.text('Meena'), findsOneWidget);
      server.answers['GET /safety/blocks'] = (200, <Object>[]);
      await tester.tap(find.text('Unblock'));
      await pumpFor(tester, 400);
      expect(find.text('You have not blocked anyone.'), findsOneWidget);
    });

    testWidgets('a shared visit is followed with its code', (tester) async {
      final server = FakeServer({
        'POST /shared/visit': (
          200,
          {'service': 'Cleaning', 'status': 'IN_PROGRESS', 'expert': 'Meena'},
        ),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, showFollowSharedVisit);
      await tester.enterText(find.byType(TextField), 'tok');
      await tester.tap(find.text('Show visit'));
      await pumpFor(tester, 400);
      expect(find.text('In progress'), findsOneWidget);
      expect(find.text('Expert: Meena'), findsOneWidget);
      expect((server.bodies['POST /shared/visit']! as Map)['token'], 'tok');
    });
  });

  group('your data', () {
    testWidgets('an open booking blocks deletion and no code is sent', (
      tester,
    ) async {
      final server = FakeServer({
        'GET /users/me/deletion': (
          200,
          {
            'blockers': ['OPEN_BOOKING'],
          },
        ),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, showYourData);
      await tester.tap(find.text('Check if I can delete'));
      await pumpFor(tester, 400);
      expect(find.textContaining('not finished yet'), findsOneWidget);
      expect(find.text('Send me a code'), findsNothing);
      expect(server.calls, isNot(contains('POST /auth/send-otp')));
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

    testWidgets('the data export is shown and nothing else is sent', (
      tester,
    ) async {
      final server = FakeServer({
        'GET /users/me/export': (
          200,
          {
            'profile': {'name': 'Asha Rao'},
          },
        ),
      });
      final c = _served(server);
      addTearDown(c.dispose);
      await _openFrom(tester, c, showYourData);
      await tester.tap(find.text('Get my data'));
      await pumpFor(tester, 400);
      expect(find.textContaining('Asha Rao'), findsOneWidget);
    });
  });
}
