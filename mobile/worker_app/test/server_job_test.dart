import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';
import 'package:worker_app/core/config/remote_config.dart';
import 'package:worker_app/core/network/backend.dart';
import 'package:worker_app/features/jobs/data/work_store.dart';
import 'package:worker_app/features/jobs/domain/job.dart';
import 'package:worker_app/features/profile/presentation/account_screens.dart';

import 'live_support.dart';

/// Answers requests from a table and remembers what was sent.
class _Server implements HttpClientAdapter {
  _Server(this.answers);

  Map<String, Object?> answers;
  bool down = false;
  final bodies = <String, Object?>{};

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    if (down) throw const FormatException('offline');
    final call = '${options.method} ${options.path}';
    bodies[call] = options.data;
    return ResponseBody.fromString(
      jsonEncode({'success': true, 'data': answers[call]}),
      200,
      headers: {
        Headers.contentTypeHeader: [Headers.jsonContentType],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}

Map<String, dynamic> _job({Object? extension, bool code = false}) => {
  'id': 'j1',
  'service': 'Cleaning',
  'stage': 'working',
  'durationMinutes': 60,
  'completionCodeRequired': code,
  'extensionRequest': extension,
};

(ProviderContainer, _Server) _start(Map<String, Object?> answers) {
  final server = _Server(answers);
  final dio = Dio(BaseOptions(baseUrl: 'http://server'))
    ..httpClientAdapter = server;
  final c = ProviderContainer(
    overrides: [
      backendProvider.overrideWithValue(Backend(dio, MemoryTokens())),
    ],
  );
  addTearDown(c.dispose);
  return (c, server);
}

/// Puts the expert on a job the way the app does: by accepting an offer.
Future<void> _onTheJob(ProviderContainer c) async {
  final work = c.read(workProvider.notifier);
  await work.setOnline(true);
  await work.pollOffer();
  await work.accept();
}

Map<String, Object?> _answers(Map<String, dynamic> job) => {
  'GET /experts/me/offers/current': {
    'offerId': 'o1',
    'answerWithinSeconds': 30,
    'job': job,
  },
  'POST /experts/me/offers/o1/accept': job,
  'GET /experts/me/jobs/active': job,
};

void main() {
  test('only a waiting request for extra time asks for an answer', () {
    expect(
      Job.fromJson(_job(extension: {'status': 'PENDING', 'minutes': 30}))
          .extraRequested,
      30,
    );
    expect(
      Job.fromJson(_job(extension: {'status': 'DECLINED', 'minutes': 30}))
          .extraRequested,
      isNull,
    );
  });

  test('a request for extra time appears and can be answered', () async {
    final (c, server) = _start(_answers(_job()));
    await _onTheJob(c);
    expect(c.read(workProvider).active!.extraRequested, isNull);

    final asked = _job(extension: {'status': 'PENDING', 'minutes': 15});
    server.answers = {'GET /experts/me/jobs/active': asked};
    await c.read(workProvider.notifier).syncJob();
    expect(c.read(workProvider).active!.extraRequested, 15);

    server.answers = {
      'POST /experts/me/jobs/j1/extension': _job(
        extension: {'status': 'APPROVED', 'minutes': 15},
      ),
    };
    await c.read(workProvider.notifier).answerExtension(true);
    expect(server.bodies['POST /experts/me/jobs/j1/extension'], {
      'approve': true,
    });
    expect(c.read(workProvider).active!.extraRequested, isNull);
  });

  test('an unreachable server marks the job as possibly out of date', () async {
    final (c, server) = _start(_answers(_job()));
    await _onTheJob(c);

    server.down = true;
    await c.read(workProvider.notifier).syncJob();
    expect(c.read(workProvider).active, isNotNull);
    expect(c.read(workProvider).stale, isTrue);

    server.down = false;
    await c.read(workProvider.notifier).syncJob();
    expect(c.read(workProvider).stale, isFalse);
  });

  test('a job given to someone else leaves the screen', () async {
    final (c, server) = _start(_answers(_job()));
    await _onTheJob(c);

    server.answers = {'GET /experts/me/jobs/active': null};
    await c.read(workProvider.notifier).syncJob();
    expect(c.read(workProvider).active, isNull);
    expect(c.read(loadErrorProvider)!.code, 'JOB_ENDED');
  });

  test('the finishing code is sent when there is one', () async {
    final (c, server) = _start(_answers(_job(code: true)));
    await _onTheJob(c);
    expect(c.read(workProvider).active!.completionCodeRequired, isTrue);

    server.answers = {
      'POST /experts/me/jobs/j1/complete': {..._job(), 'stage': 'completed'},
    };
    await c.read(workProvider.notifier).complete('4321');
    expect(server.bodies['POST /experts/me/jobs/j1/complete'], {
      'checkOutCode': '4321',
    });
  });

  test('the update gate reads the worker app minimum', () {
    final config = RemoteConfig.fromJson({
      'minCustomerVersion': '9.0.0',
      'minWorkerVersion': '0.0.1',
      'updateMandatory': true,
    });
    expect(config.mustUpdate, isFalse);
  });

  testWidgets('a past job can be reported', (tester) async {
    final server = _Server({
      'GET /experts/me/jobs': [
        {..._job(), 'pay': 200, 'area': 'Baner'},
      ],
    });
    final dio = Dio(BaseOptions(baseUrl: 'http://server'))
      ..httpClientAdapter = server;
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          backendProvider.overrideWithValue(Backend(dio, MemoryTokens())),
        ],
        child: MaterialApp.router(
          routerConfig: GoRouter(
            routes: [
              GoRoute(path: '/', builder: (_, _) => const JobHistoryScreen()),
            ],
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text('Report a problem'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'Customer was rude');
    await tester.tap(find.text('Send complaint'));
    await tester.pumpAndSettle();
    expect(server.bodies['POST /safety/bookings/j1/complaints'], {
      'category': 'BEHAVIOUR',
      'description': 'Customer was rude',
    });
  });
}
