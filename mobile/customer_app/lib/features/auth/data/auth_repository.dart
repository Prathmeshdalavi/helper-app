import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';

/// Talks to the auth endpoints that need no session.
class AuthRepository {
  AuthRepository([this._backend]);

  final Backend? _backend;

  /// Demo only: registered numbers and the name on each account.
  static const _demoUsers = {'9876543210': 'Anita Rao'};

  /// Whether [phone] already has an account. The server does not reveal the
  /// name on it, so [name] is only known in demo mode.
  Future<({bool registered, String? name})> lookup(String phone) async {
    final backend = _backend;
    if (backend == null) {
      await Future<void>.delayed(const Duration(milliseconds: 600));
      final name = _demoUsers[phone];
      return (registered: name != null, name: name);
    }
    final data = await backend.post('/auth/check-phone', {'phone': phone});
    return (registered: (data! as Map)['registered'] == true, name: null);
  }

  Future<void> sendOtp(String phone) async {
    await _backend?.post('/auth/send-otp', {'phone': phone});
  }
}

final authRepositoryProvider = Provider<AuthRepository>(
  (ref) => AuthRepository(ref.watch(backendProvider)),
);
