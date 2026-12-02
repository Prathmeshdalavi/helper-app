import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';

/// The sign-in calls that need no session.
class AuthRepository {
  AuthRepository([this._backend]);

  final Backend? _backend;

  /// Demo login: this number already has a verified expert account.
  static const demoPhone = '9876543210';
  static const demoOtp = '1234';

  Future<void> sendOtp(String phone) async {
    final backend = _backend;
    if (backend == null) {
      await Future<void>.delayed(const Duration(milliseconds: 500));
      return;
    }
    await backend.post('/auth/send-otp', {'phone': phone});
  }

  /// Demo only: with a server the session verifies the code.
  Future<bool> verifyOtp(String phone, String code) async {
    await Future<void>.delayed(const Duration(milliseconds: 600));
    return code == demoOtp;
  }

  /// Demo only.
  bool isRegistered(String phone) => phone == demoPhone;
}

final authRepositoryProvider = Provider<AuthRepository>(
  (ref) => AuthRepository(ref.watch(backendProvider)),
);
