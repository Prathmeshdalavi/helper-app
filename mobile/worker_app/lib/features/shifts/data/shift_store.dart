import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../../core/utils/clock.dart';
import '../../auth/data/session.dart';

typedef _Json = Map<String, dynamic>;

class Leave {
  Leave({
    required this.date,
    DateTime? until,
    required this.reason,
    required this.approved,
  }) : until = until ?? date;

  /// First and last day, both included.
  final DateTime date;
  final DateTime until;
  final String reason;
  final bool approved;

  bool covers(DateTime day) => !day.isBefore(date) && !day.isAfter(until);
}

/// Extra hours an expert can pick up.
class OvertimeSlot {
  const OvertimeSlot({
    required this.id,
    required this.date,
    required this.time,
    required this.pay,
    this.taken = false,
    this.full = false,
  });

  final String id;
  final DateTime date;
  final String time;
  final int pay;
  final bool taken;

  /// No places left.
  final bool full;

  /// "17:00:00" and "20:00:00" read as "5:00 PM – 8:00 PM".
  static String timeRange(String start, String end) {
    String read(String value) {
      final parts = value.split(':');
      final hour = int.parse(parts[0]);
      final twelve = hour % 12 == 0 ? 12 : hour % 12;
      return '$twelve:${parts[1]} ${hour < 12 ? 'AM' : 'PM'}';
    }

    return '${read(start)} – ${read(end)}';
  }

  factory OvertimeSlot.fromJson(Map<String, dynamic> json) => OvertimeSlot(
    id: json['id'].toString(),
    date: DateTime.parse(json['date'] as String),
    time: timeRange(json['startTime'] as String, json['endTime'] as String),
    pay: (json['pay'] as num).round(),
    taken: json['taken'] == true,
    full: json['full'] == true,
  );
}

class ShiftState {
  const ShiftState({
    this.tomorrowPresent,
    this.leaves = const [],
    this.overtime = const {},
    this.loggedOutEarly = false,
    this.workedDays,
    this.slots = const [],
  });

  /// Null until the expert answers for tomorrow.
  final bool? tomorrowPresent;
  final List<Leave> leaves;

  /// Ids of the overtime slots taken.
  final Set<String> overtime;
  final bool loggedOutEarly;

  /// Days with a finished job, from the server. Null in the demo.
  final Set<DateTime>? workedDays;

  /// Open overtime, from the server.
  final List<OvertimeSlot> slots;

  ShiftState copyWith({
    bool? tomorrowPresent,
    List<Leave>? leaves,
    Set<String>? overtime,
    bool? loggedOutEarly,
    Set<DateTime>? workedDays,
    List<OvertimeSlot>? slots,
  }) => ShiftState(
    tomorrowPresent: tomorrowPresent ?? this.tomorrowPresent,
    leaves: leaves ?? this.leaves,
    overtime: overtime ?? this.overtime,
    loggedOutEarly: loggedOutEarly ?? this.loggedOutEarly,
    workedDays: workedDays ?? this.workedDays,
    slots: slots ?? this.slots,
  );
}

class ShiftNotifier extends Notifier<ShiftState> {
  /// Days of care leave allowed each month.
  static const careLeavePerMonth = 1;
  static const careLeaveReason = 'Period leave';

  @override
  ShiftState build() {
    final today = ref.watch(todayProvider);
    if (ref.watch(backendProvider) != null) {
      if (watchSignedIn(ref)) Future.microtask(refresh);
      return const ShiftState(workedDays: {});
    }
    return ShiftState(
      leaves: [
        Leave(
          date: today.subtract(const Duration(days: 37)),
          reason: 'Family function',
          approved: true,
        ),
      ],
    );
  }

  Backend? get _backend => ref.read(backendProvider);

  void _apply(Object? data) {
    final json = data! as _Json;
    state = ShiftState(
      tomorrowPresent: json['tomorrowPresent'] as bool?,
      leaves: [
        for (final l in (json['leaves'] as List).cast<_Json>())
          if (l['status'] != 'REJECTED')
            Leave(
              date: DateTime.parse(l['date'] as String),
              until: DateTime.parse(l['until'] as String),
              reason: l['reason'] as String,
              approved: l['approved'] == true,
            ),
      ],
      loggedOutEarly: json['loggedOutEarly'] == true,
      workedDays: {
        for (final d in json['workedDays'] as List) DateTime.parse(d as String),
      },
      overtime: state.overtime,
      slots: state.slots,
    );
  }

  void _applySlots(Object? data) {
    final slots = [
      for (final s in (data! as List).cast<_Json>()) OvertimeSlot.fromJson(s),
    ];
    state = state.copyWith(
      slots: slots,
      overtime: {
        for (final s in slots)
          if (s.taken) s.id,
      },
    );
  }

  Future<void> refresh() async {
    final backend = _backend;
    if (backend == null) return;
    try {
      _apply(await backend.get('/experts/me/shifts'));
      _applySlots(await backend.get('/experts/me/overtime'));
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  Future<void> markTomorrow(bool present) async {
    final backend = _backend;
    if (backend == null) {
      state = state.copyWith(tomorrowPresent: present);
      return;
    }
    _apply(
      await backend.put('/experts/me/attendance/tomorrow', {
        'present': present,
      }),
    );
  }

  /// Demo only. Returns an error message, or null when the leave was added.
  String? applyLeave(DateTime from, DateTime to, String reason) {
    if (to.isBefore(from)) return 'The end date is before the start date';
    if (state.leaves.any(
      (l) => !to.isBefore(l.date) && !from.isAfter(l.until),
    )) {
      return 'You already have leave on those days';
    }
    if (reason == careLeaveReason) {
      if (from != to) return 'Period leave is one day at a time';
      if (careLeaveUsed(from) >= careLeavePerMonth) {
        return 'Period leave for that month is used';
      }
    }
    state = state.copyWith(
      leaves: [
        Leave(
          date: from,
          until: to,
          reason: reason,
          approved: reason == careLeaveReason,
        ),
        ...state.leaves,
      ],
    );
    return null;
  }

  /// Asks the server for leave, which checks the same rules.
  Future<void> requestLeave(DateTime from, DateTime to, String reason) async {
    String day(DateTime d) => d.toIso8601String().substring(0, 10);
    _apply(
      await _backend!.post('/experts/me/leaves', {
        'from': day(from),
        'to': day(to),
        'reason': reason,
      }),
    );
  }

  int careLeaveUsed(DateTime month) => state.leaves
      .where(
        (l) =>
            l.reason == careLeaveReason &&
            l.date.year == month.year &&
            l.date.month == month.month,
      )
      .length;

  Future<void> toggleOvertime(String id) async {
    final taken = state.overtime.contains(id);
    final backend = _backend;
    if (backend == null) {
      state = state.copyWith(
        overtime: taken
            ? ({...state.overtime}..remove(id))
            : {...state.overtime, id},
      );
      return;
    }
    final path = '/experts/me/overtime/$id';
    _applySlots(taken ? await backend.delete(path) : await backend.put(path));
  }

  /// Ends today's shift early.
  Future<void> logOutEarly([String reason = '']) async {
    final backend = _backend;
    if (backend == null) {
      state = state.copyWith(loggedOutEarly: true);
      return;
    }
    _apply(
      await backend.post('/experts/me/emergency-logout', {'reason': reason}),
    );
  }
}

final shiftProvider = NotifierProvider<ShiftNotifier, ShiftState>(
  ShiftNotifier.new,
);
