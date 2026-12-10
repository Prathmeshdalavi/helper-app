import 'dart:math';

import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../errors/app_exception.dart';
import '../storage/token_storage.dart';

/// The HerCare API: unwraps the `{success, data, error}` envelope, turns
/// failures into [AppException] and refreshes the access token once on 401.
class Backend {
  Backend(this._dio, this._tokens);

  final Dio _dio;
  final TokenStorage _tokens;

  /// Called when the refresh token is no longer accepted.
  void Function()? onSessionExpired;

  /// Told after each request whether the server could be reached.
  void Function(bool online)? onConnection;

  Future<bool>? _refreshing;

  Future<Object?> get(String path, {Map<String, dynamic>? query}) =>
      _send('GET', path, query: query);

  Future<Object?> post(String path, [Object? body, String? idempotencyKey]) =>
      _send('POST', path, body: body, key: idempotencyKey);

  Future<Object?> put(String path, [Object? body]) =>
      _send('PUT', path, body: body);

  Future<Object?> patch(String path, Object body) =>
      _send('PATCH', path, body: body);

  Future<Object?> delete(String path) => _send('DELETE', path);

  Future<void> saveTokens(Map<String, dynamic> data) => _tokens.save(
    access: data['accessToken'] as String,
    refresh: data['refreshToken'] as String,
  );

  Future<bool> hasSession() async => await _tokens.readRefreshToken() != null;

  Future<String?> readProfile() => _tokens.readProfile();

  Future<void> saveProfile(String json) => _tokens.saveProfile(json);

  /// Revokes the refresh token (best effort) and forgets both tokens.
  Future<void> endSession() async {
    final refresh = await _tokens.readRefreshToken();
    await _tokens.clear();
    if (refresh == null) return;
    try {
      await post('/auth/logout', {'refreshToken': refresh});
    } on AppException {
      // Signed out locally either way; the token expires on its own.
    }
  }

  Future<Object?> _send(
    String method,
    String path, {
    Object? body,
    Map<String, dynamic>? query,
    String? key,
    bool retried = false,
  }) async {
    try {
      final response = await _dio.request<Object?>(
        path,
        data: body,
        queryParameters: query,
        options: Options(method: method, headers: {'Idempotency-Key': ?key}),
      );
      final envelope = response.data;
      onConnection?.call(true);
      return envelope is Map ? envelope['data'] : null;
    } on DioException catch (e) {
      // Any answer from the server, even a refusal, means it can be reached.
      onConnection?.call(e.response != null);
      if (e.response?.statusCode == 401 &&
          !retried &&
          !path.startsWith('/auth/')) {
        if (await _refreshOnce()) {
          return _send(
            method,
            path,
            body: body,
            query: query,
            key: key,
            retried: true,
          );
        }
      }
      throw _toException(e);
    }
  }

  /// Concurrent 401s share one refresh: a refresh token only works once.
  Future<bool> _refreshOnce() =>
      _refreshing ??= _refresh().whenComplete(() => _refreshing = null);

  Future<bool> _refresh() async {
    final token = await _tokens.readRefreshToken();
    if (token == null) {
      onSessionExpired?.call();
      return false;
    }
    try {
      final data = await post('/auth/refresh', {'refreshToken': token});
      await saveTokens(data! as Map<String, dynamic>);
      return true;
    } on AppException catch (e) {
      // Being offline must not sign the user out.
      if (e.code != 'NETWORK_ERROR' && e.code != 'INTERNAL_ERROR') {
        await _tokens.clear();
        onSessionExpired?.call();
      }
      return false;
    }
  }

  static AppException _toException(DioException e) {
    final body = e.response?.data;
    final error = body is Map ? body['error'] : null;
    if (error is Map) {
      final details = error['details'];
      final first = details is Map && details.isNotEmpty
          ? details.values.first.toString()
          : null;
      return AppException(
        error['code']?.toString() ?? 'INTERNAL_ERROR',
        first ?? error['message']?.toString() ?? 'Something went wrong',
      );
    }
    if (e.response == null) {
      return const AppException(
        'NETWORK_ERROR',
        "Can't reach the server. Check your connection and try again.",
      );
    }
    return const AppException('INTERNAL_ERROR', 'Something went wrong');
  }

  /// A random UUID, sent as `Idempotency-Key` so a retry never pays twice.
  static String newKey() {
    final random = Random.secure();
    final bytes = List<int>.generate(16, (_) => random.nextInt(256));
    bytes[6] = (bytes[6] & 0x0f) | 0x40;
    bytes[8] = (bytes[8] & 0x3f) | 0x80;
    final hex = bytes.map((b) => b.toRadixString(16).padLeft(2, '0')).join();
    return '${hex.substring(0, 8)}-${hex.substring(8, 12)}-'
        '${hex.substring(12, 16)}-${hex.substring(16, 20)}-'
        '${hex.substring(20)}';
  }
}

/// Null means no server: the screens run on their bundled demo data, which is
/// what widget tests use. `main()` supplies the real one.
final backendProvider = Provider<Backend?>((ref) => null);

/// True only without a server (widget tests and demos). Promotional wording the
/// server has not confirmed is shown only then; with a server it comes from the
/// server or is not shown at all.
final demoContentProvider = Provider<bool>(
  (ref) => ref.watch(backendProvider) == null,
);

/// The latest failure from loading data in the background, shown by the app.
class LoadErrorNotifier extends Notifier<AppException?> {
  @override
  AppException? build() => null;

  void report(Object error) => state = error is AppException
      ? error
      : const AppException('INTERNAL_ERROR', 'Something went wrong');
}

final loadErrorProvider = NotifierProvider<LoadErrorNotifier, AppException?>(
  LoadErrorNotifier.new,
);
