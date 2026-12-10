import 'dart:convert';
import 'dart:typed_data';

import 'package:customer_app/app/router/routes.dart';
import 'package:customer_app/core/config/remote_config.dart';
import 'package:customer_app/core/errors/app_exception.dart';
import 'package:customer_app/core/network/backend.dart';
import 'package:customer_app/features/account/data/address_store.dart';
import 'package:customer_app/features/booking/data/booking_store.dart';
import 'package:customer_app/features/booking/domain/booking.dart';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'live_support.dart';
import 'test_app.dart';

/// Answers requests from a table and remembers what was asked.
class _Server implements HttpClientAdapter {
  _Server(this.answers);

  final Map<String, (int, Object?)> answers;
  final calls = <String>[];
  final bodies = <String, Object?>{};

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    final call = '${options.method} ${options.path}';
    calls.add(call);
    bodies[call] = options.data;
    final (status, data) = answers[call] ?? (200, const <Object>[]);
    return ResponseBody.fromString(
      jsonEncode(
        status == 200
            ? {'success': true, 'data': data}
            : {'success': false, 'error': data},
      ),
      status,
      headers: {
        Headers.contentTypeHeader: [Headers.jsonContentType],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

const _address = {
  'id': 'a1',
  'label': 'Home',
  'line1': '12 Lake View',
  'line2': 'Bengaluru',
  'selected': true,
  'latitude': 19.033,
  'longitude': 73.0297,
};

/// Deliberately unlike any figure bundled with the app.
const _quote = {
  'bill': {
    'service': 321.0,
    'original': 400.0,
    'platformFee': 17.5,
    'tax': 19.25,
    'travel': 0.0,
    'total': 357.75,
  },
  'terms': {'freeCancellationMinutes': 180, 'cancellationFee': 75.0},
};

ProviderContainer _container(_Server server) {
  final dio = Dio(BaseOptions(baseUrl: 'http://server'))
    ..httpClientAdapter = server;
  final backend = Backend(dio, MemoryTokens());
  final c = ProviderContainer(
    overrides: [backendProvider.overrideWithValue(backend)],
  );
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
  return c;
}

void main() {
  testWidgets('checkout shows the server price, not one worked out here', (
    tester,
  ) async {
    final server = _Server({
      'GET /users/me/addresses': (200, [_address]),
      'POST /bookings/quote': (200, _quote),
    });
    final c = _container(server);
    c.read(addressProvider.notifier).refresh();
    await pumpApp(tester, Routes.checkout, container: c);
    await pumpFor(tester, 400);

    expect(find.text('₹17.50'), findsOneWidget);
    expect(find.text('₹19.25'), findsOneWidget);
    expect(find.text('₹357.75'), findsWidgets);
    expect(find.text('₹10.00'), findsNothing);
    // The request names the visit and never an amount.
    final sent = server.bodies['POST /bookings/quote']! as Map;
    expect(sent.keys, isNot(contains('price')));
    expect(sent.keys, isNot(contains('total')));
  });

  testWidgets('a refused price is explained and nothing can be paid', (
    tester,
  ) async {
    final server = _Server({
      'GET /users/me/addresses': (200, [_address]),
      'POST /bookings/quote': (
        409,
        {'code': 'SLOT_UNAVAILABLE', 'message': 'New bookings are paused.'},
      ),
    });
    final c = _container(server);
    c.read(addressProvider.notifier).refresh();
    await pumpApp(tester, Routes.checkout, container: c);
    await pumpFor(tester, 400);

    expect(find.text('New bookings are paused.'), findsOneWidget);
    expect(find.text('₹ —'), findsOneWidget);
    await tester.tap(find.text('Pay now'));
    await pumpFor(tester, 400);
    expect(server.calls, isNot(contains('POST /bookings')));
  });

  test('a price that moved since it was shown is not charged', () async {
    final server = _Server({
      'POST /bookings': (
        200,
        {
          'id': 'b1',
          'bill': {'total': 400.0},
        },
      ),
    });
    final c = _container(server);
    addTearDown(c.dispose);
    c.read(agreedTotalProvider.notifier).set(357.75);

    await expectLater(
      c
          .read(bookingStoreProvider.notifier)
          .checkout(c.read(draftProvider)!, upiApps.first),
      throwsA(
        isA<AppException>().having((e) => e.code, 'code', 'PRICE_CHANGED'),
      ),
    );
    expect(server.calls, contains('POST /bookings/b1/cancel'));
    expect(server.calls, isNot(contains('POST /bookings/b1/pay')));
  });

  test('another address after a declined payment is a new visit', () async {
    const second = {
      'id': 'a2',
      'label': 'Work',
      'line1': '4 Hill Road',
      'line2': 'Bengaluru',
    };
    final server = _Server({
      'GET /users/me/addresses': (200, [_address, second]),
      'POST /bookings': (200, {'id': 'b1'}),
      'POST /bookings/b1/pay': (
        200,
        {
          'payment': {'id': 'p1', 'status': 'FAILED'},
        },
      ),
    });
    final c = _container(server);
    addTearDown(c.dispose);
    final addresses = c.read(addressProvider.notifier);
    await addresses.refresh();
    final store = c.read(bookingStoreProvider.notifier);
    final draft = c.read(draftProvider)!;
    expect(await store.checkout(draft, upiApps.first), isNull);

    server.answers['GET /users/me/addresses'] = (
      200,
      [
        {..._address, 'selected': false},
        {...second, 'selected': true},
      ],
    );
    await addresses.refresh();
    expect(await store.checkout(draft, upiApps.first), isNull);

    expect(server.calls.where((c) => c == 'POST /bookings'), hasLength(2));
    expect((server.bodies['POST /bookings']! as Map)['addressId'], 'a2');
  });

  test('the update gate compares version numbers', () {
    expect(RemoteConfig.isOlder('0.1.0', '0.2'), isTrue);
    expect(RemoteConfig.isOlder('1.10.0', '1.9.0'), isFalse);
    expect(RemoteConfig.isOlder('0.1.0', '0.1.0'), isFalse);
    expect(RemoteConfig.isOlder('0.1.0', ''), isFalse);
    expect(RemoteConfig.isOlder('0.1.0', 'soon'), isFalse);
  });
}
