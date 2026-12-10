import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';
import 'coin_history.dart';

/// Coins earned. They set the expert's level and are never spent.
class RewardsNotifier extends Notifier<int> {
  @override
  int build() {
    if (ref.watch(backendProvider) == null) return 42;
    return ref.watch(sessionProvider.select((s) => s.coins));
  }

  /// Demo only: the server awards coins itself.
  void add(int coins) => state += coins;
}

final rewardsProvider = NotifierProvider<RewardsNotifier, int>(
  RewardsNotifier.new,
);

typedef _Json = Map<String, dynamic>;

final _coinMonthProvider = FutureProvider.autoDispose
    .family<Map<int, Map<CoinSource, int>>, String>((ref, month) async {
      final json =
          await ref
                  .watch(backendProvider)!
                  .get('/experts/me/coins', query: {'month': month})
              as _Json;
      return {
        for (final d in (json['days'] as List).cast<_Json>())
          DateTime.parse(d['date'] as String).day: {
            for (final e in (d['sources'] as _Json).entries)
              for (final s in CoinSource.values.where((s) => s.name == e.key))
                s: (e.value as num).round(),
          },
      };
    });

/// How the coins of any day were earned. Watches the months it is asked about.
Map<CoinSource, int> Function(DateTime day) watchCoins(WidgetRef ref) {
  if (ref.watch(backendProvider) == null) return coinsOn;
  return (day) {
    final month = '${day.year}-${day.month.toString().padLeft(2, '0')}';
    return ref.watch(_coinMonthProvider(month)).value?[day.day] ?? const {};
  };
}
