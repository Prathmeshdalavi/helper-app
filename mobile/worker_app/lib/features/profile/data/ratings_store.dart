import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';
import 'ratings.dart';

typedef _Json = Map<String, dynamic>;

final _ratingsProvider = FutureProvider.autoDispose<List<MonthRating>>((
  ref,
) async {
  ref.watch(sessionProvider.select((s) => s.phone));
  final list =
      await ref.watch(backendProvider)!.get('/experts/me/ratings') as List;
  return [
    for (final m in list.cast<_Json>())
      MonthRating(
        counts: [for (final c in m['counts'] as List) (c as num).round()],
        loved: (m['loved'] as List).cast<String>(),
        advice: m['advice'] as String,
      ),
  ];
});

const _none = MonthRating(counts: [0, 0, 0, 0, 0], loved: [], advice: '');

/// This month first.
List<MonthRating> watchRatings(WidgetRef ref) {
  if (ref.watch(backendProvider) == null) return monthRatings;
  final loaded = ref.watch(_ratingsProvider).value;
  return loaded == null || loaded.isEmpty ? const [_none] : loaded;
}
