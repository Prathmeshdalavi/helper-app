import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// Auth tokens live only in the platform keystore/keychain, never in
/// SharedPreferences or logs.
class TokenStorage {
  TokenStorage([FlutterSecureStorage? storage])
    : _storage = storage ?? const FlutterSecureStorage();

  static const _accessKey = 'access_token';
  static const _refreshKey = 'refresh_token';

  final FlutterSecureStorage _storage;

  Future<String?> readAccessToken() => _storage.read(key: _accessKey);
  Future<String?> readRefreshToken() => _storage.read(key: _refreshKey);

  Future<void> save({required String access, required String refresh}) async {
    await _storage.write(key: _accessKey, value: access);
    await _storage.write(key: _refreshKey, value: refresh);
  }

  Future<void> clear() async {
    await _storage.delete(key: _accessKey);
    await _storage.delete(key: _refreshKey);
    await _storage.delete(key: _profileKey);
  }

  static const _profileKey = 'profile';

  /// The last profile the server gave, so a restart without a connection can
  /// still open the signed-in app. Never used to decide anything on its own.
  Future<String?> readProfile() async {
    try {
      return await _storage.read(key: _profileKey);
    } catch (_) {
      return null;
    }
  }

  Future<void> saveProfile(String json) async {
    try {
      await _storage.write(key: _profileKey, value: json);
    } catch (_) {
      // Only a convenience for offline starts.
    }
  }
}

final tokenStorageProvider = Provider<TokenStorage>((ref) => TokenStorage());
