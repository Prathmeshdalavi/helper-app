import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';

/// Answers requests from a table and remembers what was asked. A status of 0
/// means the network is down.
class FakeServer implements HttpClientAdapter {
  FakeServer(this.answers);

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
    if (status == 0) {
      throw DioException.connectionError(
        requestOptions: options,
        reason: 'offline',
      );
    }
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
