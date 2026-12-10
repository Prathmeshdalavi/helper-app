import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/network/backend.dart';
import '../../../core/utils/clock.dart';
import '../../../core/utils/format.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/ui.dart';
import '../data/shift_store.dart';

class OvertimeScreen extends ConsumerWidget {
  const OvertimeScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final taken = ref.watch(shiftProvider.select((s) => s.overtime));
    final today = ref.watch(todayProvider);
    final slots = ref.watch(backendProvider) != null
        ? ref.watch(shiftProvider.select((s) => s.slots))
        : [
            OvertimeSlot(
              id: 'ot1',
              date: today.add(const Duration(days: 1)),
              time: '5:00 – 8:00 PM',
              pay: 480,
            ),
            OvertimeSlot(
              id: 'ot2',
              date: today.add(const Duration(days: 2)),
              time: '7:00 – 9:00 AM',
              pay: 300,
            ),
            OvertimeSlot(
              id: 'ot3',
              date: today.add(const Duration(days: 4)),
              time: '10:00 AM – 2:00 PM',
              pay: 700,
            ),
          ];
    return AppPage(
      title: 'Overtime shifts',
      children: [
        const Text(
          'Extra hours you can pick up. Drop them any time before they start.',
          style: TextStyle(color: AppColors.textMuted),
        ),
        const SizedBox(height: 14),
        if (slots.isEmpty)
          const EmptyState(
            icon: Icons.more_time_rounded,
            title: 'No overtime right now',
            message: 'New shifts show up here.',
          ),
        for (final slot in slots)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: AppCard(
              child: Row(
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          dayDate(slot.date),
                          style: const TextStyle(fontWeight: FontWeight.w700),
                        ),
                        Text(
                          slot.time,
                          style: const TextStyle(color: AppColors.textMuted),
                        ),
                        const SizedBox(height: 6),
                        Pill(
                          'Earn about ${rupees(slot.pay)}',
                          color: AppColors.success,
                          fill: AppColors.successSoft,
                        ),
                      ],
                    ),
                  ),
                  FilledButton(
                    onPressed: slot.full && !taken.contains(slot.id)
                        ? null
                        : () => guard(
                            context,
                            () => ref
                                .read(shiftProvider.notifier)
                                .toggleOvertime(slot.id),
                          ),
                    style: FilledButton.styleFrom(
                      backgroundColor: taken.contains(slot.id)
                          ? AppColors.softLavender
                          : AppColors.lavender,
                      foregroundColor: taken.contains(slot.id)
                          ? AppColors.lavenderDeep
                          : AppColors.white,
                    ),
                    child: Text(
                      taken.contains(slot.id)
                          ? 'Drop'
                          : slot.full
                          ? 'Full'
                          : 'Take',
                    ),
                  ),
                ],
              ),
            ),
          ),
      ],
    );
  }
}
