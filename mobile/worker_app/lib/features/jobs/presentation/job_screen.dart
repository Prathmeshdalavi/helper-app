import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../app/router/routes.dart';
import '../../../core/config/remote_config.dart';
import '../../../core/errors/app_exception.dart';
import '../../../core/media/photo_picker.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/art.dart';
import '../../../shared/widgets/code_field.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/task_art.dart';
import '../../../shared/widgets/ui.dart';
import '../../support/presentation/sos_sheet.dart';
import '../data/work_store.dart';
import '../domain/job.dart';
import 'job_done_view.dart';
import 'visit_safety.dart';

/// The live job: travel, check in with the customer's code, work, finish.
class JobScreen extends ConsumerStatefulWidget {
  const JobScreen({super.key});

  /// Demo start code. With a server the customer's own code is checked there.
  static const demoStartCode = '1234';

  @override
  ConsumerState<JobScreen> createState() => _JobScreenState();
}

class _JobScreenState extends ConsumerState<JobScreen> {
  final _code = TextEditingController();
  Timer? _clock;
  bool _wrongCode = false;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _code.addListener(() => setState(() => _wrongCode = false));
    if (ref.read(workProvider).stage == JobStage.working) _startClock();
  }

  void _startClock() {
    _clock?.cancel();
    _clock = Timer.periodic(const Duration(seconds: 1), (_) => setState(() {}));
  }

  @override
  void dispose() {
    _clock?.cancel();
    _code.dispose();
    super.dispose();
  }

  bool get _onServer => ref.read(backendProvider) != null;

  Future<void> _checkIn() async {
    if (_busy) return;
    if (!_onServer && _code.text != JobScreen.demoStartCode) {
      _rejectCode();
      return;
    }
    FocusScope.of(context).unfocus();
    final work = ref.read(workProvider.notifier);
    if (!_onServer) {
      work.start();
      _startClock();
      return;
    }
    _busy = true;
    try {
      await work.start(_code.text);
      if (mounted) _startClock();
    } on AppException catch (e) {
      if (!mounted) return;
      if (e.code == 'CODE_INVALID') {
        _rejectCode();
      } else {
        toast(context, e.message);
      }
    } finally {
      _busy = false;
    }
  }

  void _rejectCode() {
    HapticFeedback.heavyImpact();
    _code.clear();
    setState(() => _wrongCode = true);
  }

  Future<void> _finish() async {
    if (_busy) return;
    String? code;
    if (ref.read(workProvider).active?.completionCodeRequired == true) {
      code = await showDialog<String>(
        context: context,
        builder: (_) => const _FinishCodeDialog(),
      );
      if (code == null || !mounted) return;
    }
    _busy = true;
    _clock?.cancel();
    HapticFeedback.heavyImpact();
    final work = ref.read(workProvider.notifier);
    final done = await guard(context, () => work.complete(code));
    _busy = false;
    if (!done && mounted) _startClock();
  }

  Future<void> _confirm(
    String title,
    String message,
    Future<void> Function() action,
  ) async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(title),
        content: Text(message),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialog, false),
            child: const Text('Not now'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(dialog, true),
            child: const Text('Report'),
          ),
        ],
      ),
    );
    if (yes != true || !mounted) return;
    if (await guard(context, action) && mounted) {
      toast(context, 'Reported to HerCare');
    }
  }

  Future<void> _photo({required bool after}) async {
    final work = ref.read(workProvider.notifier);
    if (!_onServer) {
      after ? work.addAfterPhoto() : work.addBeforePhoto();
      return;
    }
    final pick = ref.read(photoPickerProvider);
    await guard(context, () async {
      final photo = await pick();
      if (photo != null) await work.sendPhoto(photo, after: after);
    });
  }

  @override
  Widget build(BuildContext context) {
    final work = ref.watch(workProvider);
    final job = work.active;
    if (job == null) {
      return const AppPage(
        title: 'Job',
        children: [
          EmptyState(
            icon: Icons.work_off_rounded,
            title: 'No active job',
            message: 'New requests appear on Home.',
          ),
        ],
      );
    }
    final stage = work.stage;
    if (stage == JobStage.completed) {
      return JobDoneView(
        job: job,
        onDone: (stars) {
          final work = ref.read(workProvider.notifier);
          if (stars > 0) guard(context, () => work.rateCustomer(stars));
          work.clearJob();
          context.canPop() ? context.pop() : context.go(Routes.home);
        },
      );
    }

    return AppPage(
      title: job.service,
      actions: [
        IconButton(
          tooltip: 'Help',
          onPressed: () => context.push(Routes.help),
          icon: const Icon(
            Icons.headset_mic_rounded,
            color: AppColors.lavender,
          ),
        ),
        IconButton(
          tooltip: 'Emergency SOS',
          onPressed: () => showSosSheet(context),
          icon: const Icon(Icons.sos_rounded, color: AppColors.danger),
        ),
      ],
      bottom: switch (stage) {
        JobStage.onTheWay => FilledButton(
          onPressed: () =>
              guard(context, ref.read(workProvider.notifier).arrive),
          child: const Text("I've arrived"),
        ),
        JobStage.arrived => FilledButton(
          onPressed: _code.text.length == 4 && work.beforePhoto
              ? _checkIn
              : null,
          child: const Text('Start job'),
        ),
        _ => FilledButton(
          onPressed:
              work.doneTasks.length == job.tasks.length && work.afterPhoto
              ? _finish
              : null,
          style: FilledButton.styleFrom(backgroundColor: AppColors.success),
          child: const Text('Finish job'),
        ),
      },
      children: [
        _Steps(stage: stage),
        const SizedBox(height: 16),
        if (work.stale) ...[
          const Text(
            'Can’t reach the server. This job may have changed.',
            style: TextStyle(color: AppColors.danger),
          ),
          const SizedBox(height: 12),
        ],
        if (job.extraRequested != null) ...[
          _ExtraTimeRequest(minutes: job.extraRequested!),
          const SizedBox(height: 12),
        ],
        ...switch (stage) {
          JobStage.onTheWay => _travel(job),
          JobStage.arrived => _arrived(job, work),
          _ => _working(job, work),
        },
        if (_onServer) ...[
          const SizedBox(height: 12),
          if (stage == JobStage.arrived)
            TextButton.icon(
              onPressed: () => _confirm(
                'Customer not available?',
                'The visit is cancelled and reported. You can do this only '
                    'after the waiting time.',
                () async {
                  final work = ref.read(workProvider.notifier);
                  final id = ref.read(workProvider).active!.id;
                  await work.reportCustomerAbsent();
                  if (context.mounted) await offerNoShowPhotos(context, id);
                  work.leaveJob();
                },
              ),
              icon: const Icon(Icons.person_off_rounded),
              label: const Text('Customer not available'),
            ),
          if (ref.watch(remoteConfigProvider).value?.flag('chat') ?? true)
            TextButton.icon(
              onPressed: () => showAppSheet<void>(
                context,
                builder: (_) => ChatSheet(bookingId: job.id),
              ),
              icon: const Icon(Icons.chat_bubble_outline_rounded),
              label: const Text('Chat with the customer'),
            ),
          if (ref.watch(remoteConfigProvider).value?.flag('visit-sharing') ??
              true)
            TextButton.icon(
              onPressed: () => showAppSheet<void>(
                context,
                builder: (_) => ShareVisitSheet(bookingId: job.id),
              ),
              icon: const Icon(Icons.share_location_outlined),
              label: const Text('Share this job'),
            ),
          TextButton.icon(
            onPressed: () => confirmBlock(context, job.id),
            icon: const Icon(Icons.block_outlined),
            label: const Text('Block this customer'),
          ),
          if (stage != JobStage.onTheWay)
            SafetyCheckInPrompt(bookingId: job.id),
          TextButton.icon(
            onPressed: () => _confirm(
              'Alert the safety desk?',
              'This records an urgent alert. If you are in danger, call 112 '
                  'now: the app does not call anyone for you.',
              ref.read(workProvider.notifier).reportUnsafe,
            ),
            icon: const Icon(Icons.shield_rounded, color: AppColors.danger),
            label: const Text('I don’t feel safe'),
          ),
        ],
      ],
    );
  }

  List<Widget> _travel(Job job) => [
    ClipRRect(
      borderRadius: BorderRadius.circular(24),
      child: SizedBox(
        height: 240,
        child: Semantics(
          label: 'Map of the route to ${job.area}',
          child: TweenAnimationBuilder<double>(
            tween: Tween(begin: 0, end: 0.82),
            duration: const Duration(seconds: 9),
            builder: (context, v, _) => CustomPaint(
              size: Size.infinite,
              painter: MapPainter(route: true, progress: v),
            ),
          ),
        ),
      ),
    ),
    const SizedBox(height: 14),
    _CustomerCard(job: job),
    const SizedBox(height: 12),
    FilledButton.icon(
      // TODO(jobs): hand off to the maps app.
      onPressed: () => toast(
        context,
        _onServer
            ? 'Map navigation is not built yet'
            : 'Opens maps navigation (demo)',
      ),
      style: FilledButton.styleFrom(
        backgroundColor: AppColors.softLavender,
        foregroundColor: AppColors.lavenderDeep,
      ),
      icon: const Icon(Icons.navigation_rounded),
      label: Text(
        job.etaMinutes > 0 ? 'Navigate · ${job.etaMinutes} min' : 'Navigate',
      ),
    ),
  ];

  List<Widget> _arrived(Job job, WorkState work) => [
    AppCard(
      child: Column(
        children: [
          const Text(
            'Ask for the start code',
            style: TextStyle(fontSize: 17, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 4),
          Text(
            '${job.customer} has a 4 digit code in her app',
            style: const TextStyle(fontSize: 13, color: AppColors.textMuted),
          ),
          const SizedBox(height: 16),
          CodeField(
            controller: _code,
            label: 'Customer start code',
            error: _wrongCode,
            autofocus: false,
          ),
          const SizedBox(height: 10),
          Text(
            _wrongCode
                ? 'That code does not match'
                : _onServer
                ? 'It is shown on her booking'
                : 'Demo code: ${JobScreen.demoStartCode}',
            style: TextStyle(
              fontSize: 12.5,
              color: _wrongCode ? AppColors.danger : AppColors.textMuted,
            ),
          ),
        ],
      ),
    ),
    const SizedBox(height: 12),
    _PhotoTile(
      label: 'Before photo',
      taken: work.beforePhoto,
      onTap: () => _photo(after: false),
    ),
    const SizedBox(height: 12),
    _CustomerCard(job: job),
  ];

  List<Widget> _working(Job job, WorkState work) {
    final ticked = work.doneTasks;
    final seconds = DateTime.now()
        .difference(work.startedAt ?? DateTime.now())
        .inSeconds;
    final left = job.durationMinutes * 60 - seconds;
    String two(int v) => v.toString().padLeft(2, '0');
    return [
      Center(
        child: SizedBox(
          width: 180,
          height: 180,
          child: Stack(
            fit: StackFit.expand,
            children: [
              CircularProgressIndicator(
                value: (seconds / (job.durationMinutes * 60)).clamp(0, 1),
                strokeWidth: 12,
                strokeCap: StrokeCap.round,
                backgroundColor: AppColors.softLavender,
              ),
              Center(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text(
                      '${two(left.abs() ~/ 60)}:${two(left.abs() % 60)}',
                      style: const TextStyle(
                        fontSize: 34,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                    Text(
                      left >= 0 ? 'time left' : 'extra time',
                      style: const TextStyle(color: AppColors.textMuted),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
      const SectionTitle('Tick off each task'),
      MenuCard(
        children: [
          for (final t in job.tasks)
            Pressable(
              onTap: () => guard(
                context,
                () => ref.read(workProvider.notifier).toggleTask(t),
              ),
              label: t.label,
              selected: ticked.contains(t),
              child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 8),
                child: Row(
                  children: [
                    TaskArt(t, size: 44),
                    const SizedBox(width: 14),
                    Expanded(
                      child: Text(
                        t.label,
                        style: const TextStyle(fontWeight: FontWeight.w600),
                      ),
                    ),
                    Icon(
                      ticked.contains(t)
                          ? Icons.check_circle_rounded
                          : Icons.circle_outlined,
                      color: ticked.contains(t)
                          ? AppColors.success
                          : AppColors.lavenderLight,
                      size: 28,
                    ),
                  ],
                ),
              ),
            ),
        ],
      ),
      const SizedBox(height: 12),
      _PhotoTile(
        label: 'After photo',
        taken: work.afterPhoto,
        onTap: () => _photo(after: true),
      ),
    ];
  }
}

class _ExtraTimeRequest extends ConsumerWidget {
  const _ExtraTimeRequest({required this.minutes});

  final int minutes;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    void answer(bool approve) => guard(
      context,
      () => ref.read(workProvider.notifier).answerExtension(approve),
    );
    return AppCard(
      color: AppColors.warningSoft,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            'Can you stay $minutes more minutes?',
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
          Row(
            children: [
              TextButton(
                onPressed: () => answer(false),
                child: const Text('No'),
              ),
              TextButton(
                onPressed: () => answer(true),
                child: const Text('Yes, I can'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _FinishCodeDialog extends StatefulWidget {
  const _FinishCodeDialog();

  @override
  State<_FinishCodeDialog> createState() => _FinishCodeDialogState();
}

class _FinishCodeDialogState extends State<_FinishCodeDialog> {
  final _code = TextEditingController();

  @override
  void dispose() {
    _code.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
    title: const Text('Ask for the finishing code'),
    content: TextField(
      controller: _code,
      autofocus: true,
      keyboardType: TextInputType.number,
      maxLength: 4,
      decoration: const InputDecoration(labelText: 'Finishing code'),
    ),
    actions: [
      TextButton(
        onPressed: () => Navigator.pop(context),
        child: const Text('Cancel'),
      ),
      TextButton(
        onPressed: () => Navigator.pop(context, _code.text.trim()),
        child: const Text('Finish'),
      ),
    ],
  );
}

class _Steps extends StatelessWidget {
  const _Steps({required this.stage});

  final JobStage stage;

  @override
  Widget build(BuildContext context) => Row(
    children: [
      for (final s in JobStage.values.take(3))
        Expanded(
          child: Padding(
            padding: const EdgeInsets.only(right: 6),
            child: Column(
              children: [
                AnimatedContainer(
                  duration: const Duration(milliseconds: 300),
                  height: 6,
                  decoration: BoxDecoration(
                    color: s.index <= stage.index
                        ? AppColors.lavender
                        : AppColors.border,
                    borderRadius: BorderRadius.circular(3),
                  ),
                ),
                const SizedBox(height: 5),
                Text(
                  s.label,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: s == stage ? FontWeight.w700 : FontWeight.w500,
                    color: s == stage
                        ? AppColors.lavender
                        : AppColors.textMuted,
                  ),
                ),
              ],
            ),
          ),
        ),
    ],
  );
}

class _CustomerCard extends StatelessWidget {
  const _CustomerCard({required this.job});

  final Job job;

  @override
  Widget build(BuildContext context) => AppCard(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            const ExpertAvatar(size: 44, seed: 1, label: 'Customer picture'),
            const SizedBox(width: 12),
            Expanded(
              child: Text(
                job.customer,
                style: const TextStyle(
                  fontSize: 16,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
            // TODO(jobs): call and chat through a masked number.
            IconButton.filledTonal(
              tooltip: 'Call customer',
              onPressed: () => toast(context, 'Calls are masked (demo)'),
              icon: const Icon(Icons.call_rounded),
            ),
            IconButton.filledTonal(
              tooltip: 'Message customer',
              onPressed: () => toast(context, 'Chat is not built yet'),
              icon: const Icon(Icons.chat_bubble_rounded),
            ),
          ],
        ),
        const SizedBox(height: 10),
        Text(job.address),
        if (job.note.isNotEmpty) ...[
          const SizedBox(height: 8),
          Pill(
            job.note,
            icon: Icons.sticky_note_2_rounded,
            color: AppColors.warning,
            fill: AppColors.warningSoft,
          ),
        ],
      ],
    ),
  );
}

/// The demo only marks the photo done; with a server it is taken and uploaded.
class _PhotoTile extends StatelessWidget {
  const _PhotoTile({
    required this.label,
    required this.taken,
    required this.onTap,
  });

  final String label;
  final bool taken;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => AppCard(
    color: taken ? AppColors.successSoft : AppColors.card,
    onTap: taken ? null : onTap,
    child: Row(
      children: [
        IconTile(
          taken ? Icons.check_rounded : Icons.photo_camera_rounded,
          color: taken ? AppColors.success : AppColors.lavender,
          fill: taken ? AppColors.card : AppColors.softLavender,
        ),
        const SizedBox(width: 14),
        Expanded(
          child: Text(
            taken ? '$label added' : 'Take ${label.toLowerCase()}',
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
        ),
      ],
    ),
  );
}
