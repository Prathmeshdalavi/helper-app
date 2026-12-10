import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import 'demo_instant.dart';
import 'demo_schedule.dart';

typedef _Json = Map<String, dynamic>;

int _whole(Object? value) => (value as num?)?.round() ?? 0;

/// What can be booked on one day.
class ScheduleDay {
  const ScheduleDay({
    required this.durations,
    required this.slots,
    this.loading = false,
  });

  final List<DurationOption> durations;
  final List<TimeSlot> slots;
  final bool loading;

  List<TimeSlot> slotsFor(DayPart part) => [
    for (final s in slots)
      if (s.part == part) s,
  ];

  bool get soldOut => !loading && slots.isEmpty;

  static const waiting = ScheduleDay(durations: [], slots: [], loading: true);
}

final _scheduleProvider = FutureProvider.autoDispose
    .family<ScheduleDay, String>((ref, date) async {
      final json =
          await ref
                  .watch(backendProvider)!
                  .get('/booking/availability', query: {'date': date})
              as _Json;
      return ScheduleDay(
        durations: [
          for (final d in (json['durations'] as List).cast<_Json>())
            DurationOption(
              minutes: _whole(d['minutes']),
              price: _whole(d['price']),
              originalPrice: _whole(d['originalPrice']),
            ),
        ],
        slots: [
          for (final s in (json['slots'] as List).cast<_Json>())
            TimeSlot(
              minuteOfDay: _whole(s['minuteOfDay']),
              extra: _whole(s['extra']),
              startAt: DateTime.parse(s['startAt'] as String).toLocal(),
            ),
        ],
      );
    });

ScheduleDay watchSchedule(WidgetRef ref, DateTime day, DateTime now) {
  if (ref.watch(backendProvider) == null) {
    return ScheduleDay(
      durations: DemoSchedule.durations,
      slots: [
        for (final part in DayPart.values)
          ...DemoSchedule.slotsFor(day, now, part),
      ],
    );
  }
  final date = day.toIso8601String().substring(0, 10);
  return ref.watch(_scheduleProvider(date)).value ?? ScheduleDay.waiting;
}

/// Who can come right now.
class InstantData {
  const InstantData({required this.helpers, required this.durations});

  /// Never empty: [nobody] stands in when no helper is free.
  final List<InstantHelper> helpers;
  final List<InstantDuration> durations;

  static const nobody = InstantHelper(
    id: 'best',
    name: 'No helper free',
    etaMinutes: 0,
    maxMinutes: 0,
    rating: 0,
    mapX: 0.30,
    mapY: 0.66,
  );

  static const demo = InstantData(
    helpers: DemoInstant.helpers,
    durations: DemoInstant.durations,
  );
}

final _instantProvider = FutureProvider.autoDispose<InstantData>((ref) async {
  final json =
      await ref.watch(backendProvider)!.get('/booking/instant/availability')
          as _Json;
  final helpers = [
    for (final h in (json['helpers'] as List).cast<_Json>())
      InstantHelper(
        id: h['id'] as String,
        name: h['name'] as String,
        etaMinutes: _whole(h['etaMinutes']),
        maxMinutes: _whole(h['maxMinutes']),
        rating: (h['rating'] as num?)?.toDouble() ?? 0,
        mapX: (h['mapX'] as num).toDouble(),
        mapY: (h['mapY'] as num).toDouble(),
      ),
  ];
  return InstantData(
    helpers: helpers.isEmpty ? const [InstantData.nobody] : helpers,
    durations: [
      for (final d in (json['durations'] as List).cast<_Json>())
        InstantDuration(
          minutes: _whole(d['minutes']),
          price: _whole(d['price']),
          originalPrice: _whole(d['originalPrice']),
        ),
    ],
  );
});

InstantData watchInstant(WidgetRef ref) {
  if (ref.watch(backendProvider) == null) return InstantData.demo;
  return ref.watch(_instantProvider).value ??
      const InstantData(
        helpers: [InstantData.nobody],
        durations: DemoInstant.durations,
      );
}
