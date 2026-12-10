import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import '../domain/auth_args.dart';

/// Who is signed in.
class Session {
  const Session({this.name, this.phone, this.email, this.gender});

  final String? name;

  /// Optional contact email.
  final String? email;

  /// 'Male', 'Female' or 'Other'; optional.
  final String? gender;

  /// 10 digit number without the country code.
  final String? phone;

  factory Session.fromJson(Map<String, dynamic> user) {
    final phone = user['phone']?.toString() ?? '';
    return Session(
      name: user['name'] as String?,
      email: user['email'] as String?,
      gender: user['gender'] as String?,
      phone: phone.length > 10 ? phone.substring(phone.length - 10) : phone,
    );
  }

  bool get signedIn => phone != null;

  String get firstName {
    final n = (name ?? '').trim();
    return n.isEmpty ? '' : n.split(RegExp(r'\s+')).first;
  }

  String get initial => firstName.isEmpty ? 'H' : firstName[0].toUpperCase();

  String get prettyPhone {
    final p = phone;
    if (p == null || p.length != 10) return '';
    return '+91 ${p.substring(0, 5)} ${p.substring(5)}';
  }
}

class SessionNotifier extends Notifier<Session> {
  @override
  Session build() {
    ref.watch(backendProvider)?.onSessionExpired = () =>
        state = const Session();
    return const Session();
  }

  Backend? get _backend => ref.read(backendProvider);

  void signIn({String? name, required String phone}) =>
      state = Session(name: name, phone: phone);

  /// Reopens a stored session. True when the user is signed in.
  Future<bool> restore() async {
    final backend = _backend;
    if (backend == null || !await backend.hasSession()) return false;
    try {
      final user = await backend.get('/users/me');
      state = Session.fromJson(user! as Map<String, dynamic>);
      await backend.saveProfile(jsonEncode(user));
      return true;
    } on AppException catch (e) {
      // Without a connection (or while the server is down) the person is still
      // signed in: reopen the app as they left it and refresh when it is back.
      if (e.code == 'NETWORK_ERROR' || e.code == 'INTERNAL_ERROR') {
        final cached = await backend.readProfile();
        if (cached != null) {
          state = Session.fromJson(jsonDecode(cached) as Map<String, dynamic>);
          return true;
        }
      }
      ref.read(loadErrorProvider.notifier).report(e);
      return false;
    }
  }

  /// Checks the code with the server and signs in. Returns the signed-in name.
  /// Only called when there is a backend.
  Future<String?> verifyOtp(AuthArgs args, String otp) async {
    final backend = _backend!;
    final data = await backend.post('/auth/verify-otp', {
      'phone': args.phone,
      'otp': otp,
      if (args.name != null && args.name!.trim().isNotEmpty)
        'name': args.name!.trim(),
      if (args.email != null && args.email!.trim().isNotEmpty)
        'email': args.email!.trim(),
    }) as Map<String, dynamic>;
    await backend.saveTokens(data);
    await backend.saveProfile(jsonEncode(data['user']));
    state = Session.fromJson(data['user'] as Map<String, dynamic>);
    return state.name;
  }

  Future<void> updateProfile({
    String? name,
    String? email,
    String? gender,
  }) async {
    final backend = _backend;
    if (backend == null) {
      state = Session(
        name: name ?? state.name,
        phone: state.phone,
        email: email ?? state.email,
        gender: gender ?? state.gender,
      );
      return;
    }
    final user = await backend.patch('/users/me', {
      'name': ?name,
      'email': ?email,
      'gender': ?gender,
    });
    state = Session.fromJson(user! as Map<String, dynamic>);
    await backend.saveProfile(jsonEncode(user));
  }

  void signOut() {
    state = const Session();
    _backend?.endSession();
  }
}

final sessionProvider = NotifierProvider<SessionNotifier, Session>(
  SessionNotifier.new,
);
