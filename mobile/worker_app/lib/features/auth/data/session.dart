import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';

typedef _Json = Map<String, dynamic>;

/// Who is signed in.
class Session {
  const Session({
    this.phone,
    this.name = '',
    this.area = '',
    this.language = 'English',
    this.serverExpertId,
    this.profileComplete = false,
    this.online = false,
    this.coins = 0,
  });

  final String? phone;
  final String name;
  final String area;
  final String language;

  /// The server's expert number, e.g. "HC-100002".
  final String? serverExpertId;
  final bool profileComplete;

  /// Whether the server had this expert online when last asked.
  final bool online;
  final int coins;

  factory Session.fromJson(Map<String, dynamic> json) {
    final phone = json['phone']?.toString() ?? '';
    return Session(
      phone: phone.length > 10 ? phone.substring(phone.length - 10) : phone,
      name: json['name'] as String? ?? '',
      area: json['area'] as String? ?? '',
      language: json['language'] as String? ?? 'English',
      serverExpertId: json['expertId'] as String?,
      profileComplete: json['profileComplete'] == true,
      online: json['online'] == true,
      coins: (json['coins'] as num?)?.round() ?? 0,
    );
  }

  bool get signedIn => phone != null;

  String get firstName {
    final n = name.trim();
    return n.isEmpty ? 'there' : n.split(RegExp(r'\s+')).first;
  }

  String get expertId =>
      serverExpertId ??
      'HC-${(phone ?? '000000').substring((phone?.length ?? 6) - 6)}';

  Session copyWith({
    String? phone,
    String? name,
    String? area,
    String? language,
  }) => Session(
    phone: phone ?? this.phone,
    name: name ?? this.name,
    area: area ?? this.area,
    language: language ?? this.language,
    serverExpertId: serverExpertId,
    profileComplete: profileComplete,
    online: online,
    coins: coins,
  );
}

class SessionNotifier extends Notifier<Session> {
  @override
  Session build() {
    ref.watch(backendProvider)?.onSessionExpired = () =>
        state = Session(language: stateOrNull?.language ?? 'English');
    return const Session();
  }

  Backend? get _backend => ref.read(backendProvider);

  void signIn({required String phone, String name = '', String area = ''}) =>
      state = state.copyWith(phone: phone, name: name, area: area);

  /// Applies an `/experts/me` answer.
  void apply(Object? json) => state = Session.fromJson(json! as _Json);

  Future<void> reload() async {
    final backend = _backend;
    if (backend == null) return;
    final json = await backend.get('/experts/me');
    apply(json);
    await backend.saveProfile(jsonEncode(json));
  }

  /// Reopens a stored session. True when the expert is signed in.
  Future<bool> restore() async {
    final backend = _backend;
    if (backend == null || !await backend.hasSession()) return false;
    try {
      await reload();
      return true;
    } on AppException catch (e) {
      // Without a connection (or while the server is down) the expert is still
      // signed in: reopen the app as it was left and refresh when it is back.
      if (e.code == 'NETWORK_ERROR' || e.code == 'INTERNAL_ERROR') {
        final cached = await backend.readProfile();
        if (cached != null) {
          apply(jsonDecode(cached));
          return true;
        }
      }
      ref.read(loadErrorProvider.notifier).report(e);
      return false;
    }
  }

  /// Checks the code with the server and signs in. Only with a backend.
  Future<void> verifyOtp(String phone, String otp) async {
    final backend = _backend!;
    final data = await backend.post('/auth/worker/verify-otp', {
      'phone': phone,
      'otp': otp,
    }) as _Json;
    await backend.saveTokens(data);
    await reload();
  }

  Future<void> setProfile({
    required String name,
    required String area,
    List<String> skills = const [],
  }) async {
    final backend = _backend;
    if (backend == null) {
      state = state.copyWith(name: name, area: area);
      return;
    }
    apply(
      await backend.put('/experts/me/profile', {
        'name': name,
        'area': area,
        'skills': skills,
      }),
    );
  }

  Future<void> setLanguage(String language) async {
    final backend = _backend;
    final before = state;
    state = state.copyWith(language: language);
    if (backend == null || !before.signedIn) return;
    try {
      await backend.put('/experts/me/language', {'language': language});
    } catch (_) {
      state = before;
      rethrow;
    }
  }

  void signOut() {
    state = Session(language: state.language);
    _backend?.endSession();
  }
}

final sessionProvider = NotifierProvider<SessionNotifier, Session>(
  SessionNotifier.new,
);

/// Loads data whenever a different expert signs in. For use in `build`.
bool watchSignedIn(Ref ref) {
  if (ref.watch(backendProvider) == null) return false;
  return ref.watch(sessionProvider.select((s) => s.phone)) != null;
}
