import 'dart:convert';
import 'dart:typed_data';

import 'package:customer_app/app/app_theme.dart';
import 'package:customer_app/core/errors/app_exception.dart';
import 'package:customer_app/core/location/location_service.dart';
import 'package:customer_app/core/network/backend.dart';
import 'package:customer_app/features/account/presentation/saved_addresses_sheet.dart';
import 'package:customer_app/features/booking/domain/booking.dart';
import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'live_support.dart';
import 'test_app.dart';

class _Server implements HttpClientAdapter {
  _Server({this.served = true});

  final bool served;
  final sent = <String, Object?>{};

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    sent['${options.method} ${options.path}'] =
        options.data ?? options.queryParameters;
    return ResponseBody.fromString(
      jsonEncode({
        'success': true,
        'data': options.path == '/zones/check'
            ? {'serviceable': served}
            : const <Object>[],
      }),
      200,
      headers: {
        Headers.contentTypeHeader: [Headers.jsonContentType],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

const _pinned = Address(
  id: 'a1',
  label: 'Home',
  line1: '12 Lake View',
  line2: 'Bengaluru',
  latitude: 12.93,
  longitude: 77.62,
);

Future<void> _openForm(
  WidgetTester tester,
  _Server server, {
  Address? existing,
  Future<GeoPoint> Function()? locate,
}) async {
  await tester.runAsync(loadAppFont);
  tester.view.physicalSize = const Size(1170, 2532);
  tester.view.devicePixelRatio = 3;
  addTearDown(tester.view.reset);
  final dio = Dio(BaseOptions(baseUrl: 'http://server'))
    ..httpClientAdapter = server;
  await tester.pumpWidget(
    ProviderScope(
      overrides: [
        backendProvider.overrideWithValue(Backend(dio, MemoryTokens())),
        currentLocationProvider.overrideWithValue(
          locate ?? () async => (latitude: 19.03, longitude: 73.09),
        ),
      ],
      child: MaterialApp(
        theme: AppTheme.light(),
        home: Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              onPressed: () => showAddressForm(context, existing: existing),
              child: const Text('open'),
            ),
          ),
        ),
      ),
    ),
  );
  await tester.tap(find.text('open'));
  await pumpFor(tester, 600);
}

Future<void> _tap(WidgetTester tester, String text) async {
  await tester.ensureVisible(find.text(text));
  await tester.tap(find.text(text));
  await pumpFor(tester, 600);
}

void main() {
  testWidgets('an added location is checked and saved with the address', (
    tester,
  ) async {
    final server = _Server();
    await _openForm(tester, server);
    await tester.enterText(find.byType(TextField).first, '12 Lake View');
    await tester.enterText(find.byType(TextField).last, 'Kamothe, Panvel');
    await _tap(tester, 'Use my current location');

    expect(find.text('We serve this location.'), findsOneWidget);
    await _tap(tester, 'Save address');
    final body = server.sent['POST /users/me/addresses']! as Map;
    expect(body['latitude'], 19.03);
    expect(body['longitude'], 73.09);
  });

  testWidgets('an unserved place offers the waiting list', (tester) async {
    final server = _Server(served: false);
    await _openForm(tester, server);
    await _tap(tester, 'Use my current location');

    expect(find.text('We do not serve this location yet.'), findsOneWidget);
    await _tap(tester, 'Join the waiting list');
    expect(server.sent['POST /zones/waitlist'], {
      'latitude': 19.03,
      'longitude': 73.09,
    });
    expect(find.text('You are on the waiting list.'), findsOneWidget);
  });

  testWidgets('a refused permission is explained and nothing is added', (
    tester,
  ) async {
    final server = _Server();
    await _openForm(
      tester,
      server,
      locate: () async => throw const AppException(
        'LOCATION_UNAVAILABLE',
        'Location permission was not given.',
      ),
    );
    await _tap(tester, 'Use my current location');

    expect(find.text('Location permission was not given.'), findsOneWidget);
    expect(find.text('Location added'), findsNothing);
    expect(server.sent, isNot(contains('GET /zones/check')));
  });

  testWidgets('editing keeps the saved location', (tester) async {
    final server = _Server();
    await _openForm(tester, server, existing: _pinned);
    await tester.enterText(find.byType(TextField).first, '14 Lake View');
    await _tap(tester, 'Update');

    final body = server.sent['PUT /users/me/addresses/a1']! as Map;
    expect(body['latitude'], 12.93);
    expect(body['longitude'], 77.62);
  });

  testWidgets('another area drops the saved location', (tester) async {
    final server = _Server();
    await _openForm(tester, server, existing: _pinned);
    await tester.enterText(find.byType(TextField).last, 'Mysuru');
    await pumpFor(tester, 300);
    expect(find.textContaining('The area changed'), findsOneWidget);
    await _tap(tester, 'Update');

    final body = server.sent['PUT /users/me/addresses/a1']! as Map;
    expect(body['latitude'], isNull);
    expect(body['longitude'], isNull);
  });
}
