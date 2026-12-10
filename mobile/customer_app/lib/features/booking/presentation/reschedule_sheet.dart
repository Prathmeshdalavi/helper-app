import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/premium.dart';
import '../data/availability.dart';
import '../data/booking_store.dart';
import '../domain/booking.dart';
import '../domain/when.dart';

/// Moves a scheduled visit to another time the server is offering.
Future<void> showRescheduleSheet(BuildContext context, Booking booking) =>
    showPremiumSheet<void>(
      context,
      builder: (_) => _Reschedule(booking: booking),
    );

class _Reschedule extends ConsumerStatefulWidget {
  const _Reschedule({required this.booking});

  final Booking booking;

  @override
  ConsumerState<_Reschedule> createState() => _RescheduleState();
}

class _RescheduleState extends ConsumerState<_Reschedule> {
  final _now = DateTime.now();
  late DateTime _day = DateTime(_now.year, _now.month, _now.day);
  DateTime? _picked;
  bool _saving = false;

  Future<void> _save() async {
    final start = _picked;
    if (start == null || _saving) return;
    setState(() => _saving = true);
    final ok = await guard(
      context,
      () => ref
          .read(bookingStoreProvider.notifier)
          .reschedule(widget.booking.id, start),
    );
    if (!mounted) return;
    if (!ok) {
      setState(() => _saving = false);
      return;
    }
    toast(context, 'Your visit has been moved.');
    Navigator.of(context).pop();
  }

  @override
  Widget build(BuildContext context) {
    final rules = widget.booking.rules;
    final left = rules.rescheduleLimit - rules.reschedulesUsed;
    final day = watchSchedule(ref, _day, _now);
    final first = DateTime(_now.year, _now.month, _now.day);
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 18, 20, 24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'Reschedule',
            style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 6),
          Text(
            left <= 0
                ? 'This booking cannot be moved again.'
                : 'Free until ${rules.cutoffLabel} before the visit.',
            style: const TextStyle(fontSize: 13, color: AppInk.muted),
          ),
          if (left > 0) ...[
            const SizedBox(height: 14),
            Wrap(
              spacing: 8,
              children: [
                for (var i = 0; i < 7; i++)
                  ChoiceChip(
                    label: Text(dayLabel(first.add(Duration(days: i)), _now)),
                    selected: _day == first.add(Duration(days: i)),
                    onSelected: (_) => setState(() {
                      _day = first.add(Duration(days: i));
                      _picked = null;
                    }),
                  ),
              ],
            ),
            const SizedBox(height: 12),
            if (day.loading)
              const Center(child: CircularProgressIndicator())
            else if (day.slots.isEmpty)
              const Text('No times are left on this day.')
            else
              Wrap(
                spacing: 8,
                runSpacing: 4,
                children: [
                  for (final slot in day.slots)
                    if (slot.startAt != null)
                      ChoiceChip(
                        label: Text(clockLabel(slot.startAt!)),
                        selected: _picked == slot.startAt,
                        onSelected: (_) =>
                            setState(() => _picked = slot.startAt),
                      ),
                ],
              ),
            const SizedBox(height: 18),
            PrimaryButton(
              label: _saving ? 'Moving…' : 'Move visit',
              onPressed: _picked == null ? null : _save,
            ),
          ],
        ],
      ),
    );
  }
}
