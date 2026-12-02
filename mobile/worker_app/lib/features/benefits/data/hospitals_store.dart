import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';

typedef _Json = Map<String, dynamic>;

/// Name, area and how far it is in km, when the server knows.
typedef Hospital = (String, String, double?);

const _demoHospitals = <Hospital>[
  ('Sample City Hospital', 'Thane West', 1.4),
  ('Sample Women and Child Clinic', 'Manpada', 2.1),
  ('Sample General Hospital', 'Kolshet Road', 3.0),
  ('Sample Heart Centre', 'Hiranandani Estate', 3.6),
];

final _hospitalsProvider = FutureProvider.autoDispose
    .family<List<Hospital>, String>((ref, query) async {
      final list =
          await ref
                  .watch(backendProvider)!
                  .get('/experts/hospitals', query: {'q': query})
              as List;
      return [
        for (final h in list.cast<_Json>())
          (
            h['name'] as String,
            h['area'] as String,
            (h['distanceKm'] as num?)?.toDouble(),
          ),
      ];
    });

/// Cashless hospitals matching [query]. Null while loading.
List<Hospital>? watchHospitals(WidgetRef ref, String query) {
  if (ref.watch(backendProvider) == null) {
    return _demoHospitals
        .where(
          (h) => '${h.$1} ${h.$2}'.toLowerCase().contains(query.toLowerCase()),
        )
        .toList();
  }
  final found = ref.watch(_hospitalsProvider(query));
  return found.value ?? (found.hasError ? const [] : null);
}
