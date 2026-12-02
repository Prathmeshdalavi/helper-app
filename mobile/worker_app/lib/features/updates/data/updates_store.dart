import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../../shared/widgets/art.dart';
import '../../auth/data/session.dart';
import 'demo_updates.dart';

typedef _Json = Map<String, dynamic>;
typedef News = ({List<AppUpdate> updates, List<Story> stories});

final _newsProvider = FutureProvider.autoDispose<News>((ref) async {
  ref.watch(sessionProvider.select((s) => s.phone));
  final json =
      await ref.watch(backendProvider)!.get('/experts/me/updates') as _Json;
  return (
    updates: [
      for (final u in (json['updates'] as List).cast<_Json>())
        AppUpdate(
          u['kind'] == UpdateKind.incentive.name
              ? UpdateKind.incentive
              : UpdateKind.info,
          u['title'] as String,
          u['body'] as String,
          (u['daysAgo'] as num).round(),
        ),
    ],
    stories: [
      for (final s in (json['stories'] as List).cast<_Json>())
        Story(
          HeroScene.values.where((v) => v.name == s['scene']).firstOrNull ??
              HeroScene.earn,
          s['title'] as String,
          s['body'] as String,
        ),
    ],
  );
});

/// Announcements and stories. Empty while the server has not answered.
News watchNews(WidgetRef ref) {
  if (ref.watch(backendProvider) == null) {
    return (updates: demoUpdates, stories: demoStories);
  }
  return ref.watch(_newsProvider).value ??
      (updates: const <AppUpdate>[], stories: const <Story>[]);
}
