import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';

class Referral {
  const Referral(this.name, this.phone, this.status);

  final String name;
  final String phone;
  final String status;
}

class ReferNotifier extends Notifier<List<Referral>> {
  @override
  List<Referral> build() {
    if (watchSignedIn(ref)) Future.microtask(refresh);
    return const [];
  }

  void _apply(Object? data) => state = [
    for (final r in (data! as List).cast<Map<String, dynamic>>())
      Referral(
        r['name'] as String,
        r['phone'] as String,
        r['status'] as String,
      ),
  ];

  Future<void> refresh() async {
    final backend = ref.read(backendProvider);
    if (backend == null) return;
    try {
      _apply(await backend.get('/experts/me/referrals'));
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  /// Records the invite on the server, which sends the message.
  Future<void> invite(String name, String phone) async {
    _apply(
      await ref.read(backendProvider)!.post('/experts/me/referrals', {
        'name': name,
        'phone': phone,
      }),
    );
  }

  /// Demo only.
  bool add(String name, String phone) {
    if (state.any((r) => r.phone == phone)) return false;
    state = [Referral(name, phone, 'Invited'), ...state];
    return true;
  }
}

final referProvider = NotifierProvider<ReferNotifier, List<Referral>>(
  ReferNotifier.new,
);
