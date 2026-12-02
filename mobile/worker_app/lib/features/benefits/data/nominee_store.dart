import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';

typedef _Json = Map<String, dynamic>;

class Nominee {
  const Nominee(this.name, this.relation);

  final String name;
  final String relation;
}

class Policy {
  const Policy({
    required this.number,
    required this.plan,
    required this.cover,
    required this.validTill,
  });

  final String number;
  final String plan;
  final int cover;
  final DateTime validTill;
}

class PolicyNotifier extends Notifier<Map<String, Policy>> {
  @override
  Map<String, Policy> build() {
    ref.watch(sessionProvider.select((s) => s.phone));
    return const {};
  }

  void set(Map<String, Policy> policies) => state = policies;
}

/// The expert's policies from the server, by 'health' or 'accident'.
final policyProvider = NotifierProvider<PolicyNotifier, Map<String, Policy>>(
  PolicyNotifier.new,
);

/// One nominee covers both policies.
class NomineeNotifier extends Notifier<Nominee?> {
  @override
  Nominee? build() {
    if (watchSignedIn(ref)) Future.microtask(refresh);
    return null;
  }

  void _apply(Object? data) {
    final json = data! as _Json;
    ref.read(policyProvider.notifier).set({
      for (final p in (json['policies'] as List).cast<_Json>())
        (p['kind'] as String).toLowerCase(): Policy(
          number: p['policyNo'] as String,
          plan: p['plan'] as String,
          cover: (p['cover'] as num).round(),
          validTill: DateTime.parse(p['validTill'] as String),
        ),
    });
    final nominee = json['nominee'] as _Json?;
    state = nominee == null
        ? null
        : Nominee(nominee['name'] as String, nominee['relation'] as String);
  }

  Future<void> refresh() async {
    final backend = ref.read(backendProvider);
    if (backend == null) return;
    try {
      _apply(await backend.get('/experts/me/insurance'));
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  Future<void> save(String name, String relation) async {
    final backend = ref.read(backendProvider);
    if (backend == null) {
      state = Nominee(name, relation);
      return;
    }
    _apply(
      await backend.put('/experts/me/nominee', {
        'name': name,
        'relation': relation,
      }),
    );
  }
}

final nomineeProvider = NotifierProvider<NomineeNotifier, Nominee?>(
  NomineeNotifier.new,
);
