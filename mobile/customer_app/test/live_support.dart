import 'dart:io';

import 'package:dio/dio.dart';
import 'package:customer_app/core/network/backend.dart';
import 'package:customer_app/core/storage/token_storage.dart';

/// Tokens kept in memory: tests have no secure storage.
class MemoryTokens extends TokenStorage {
  String? access;
  String? refresh;

  @override
  Future<String?> readAccessToken() async => access;
  @override
  Future<String?> readRefreshToken() async => refresh;
  @override
  Future<void> save({required String access, required String refresh}) async {
    this.access = access;
    this.refresh = refresh;
  }

  @override
  Future<void> clear() async => access = refresh = profile = null;

  String? profile;
  @override
  Future<String?> readProfile() async => profile;
  @override
  Future<void> saveProfile(String json) async => profile = json;
}

/// A [Backend] wired like the app's own client.
Backend liveBackend(String url, MemoryTokens tokens) {
  final dio = Dio(BaseOptions(baseUrl: url));
  dio.interceptors.add(
    InterceptorsWrapper(
      onRequest: (options, handler) {
        if (!options.path.startsWith('/auth/') && tokens.access != null) {
          options.headers['Authorization'] = 'Bearer ${tokens.access}';
        }
        handler.next(options);
      },
    ),
  );
  return Backend(dio, tokens);
}

/// Reads the code a development backend printed for [phone].
Future<String> otpFor(String log, String phone) async {
  final tail = phone.substring(6);
  for (var i = 0; i < 40; i++) {
    final text = String.fromCharCodes(
      File(log).readAsBytesSync().where((b) => b != 0),
    );
    final hits = RegExp('OTP for \\+91\\*+$tail is (\\d{4})').allMatches(text);
    if (hits.isNotEmpty) return hits.last.group(1)!;
    await Future<void>.delayed(const Duration(milliseconds: 250));
  }
  throw StateError('No OTP in $log');
}
