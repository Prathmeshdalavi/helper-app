import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/config/remote_config.dart';
import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/ui.dart';

/// Screens that exist only with a server: verification progress, past jobs,
/// notifications and emergency contacts.

typedef _Json = Map<String, dynamic>;

List<_Json> _list(Object? data) => (data as List? ?? const []).cast<_Json>();

final onboardingProvider = FutureProvider.autoDispose<_Json>((ref) async {
  final backend = ref.watch(backendProvider)!;
  final view = await backend.get('/experts/me/onboarding') as _Json;
  final earnings = await backend.get('/experts/me/earnings') as _Json;
  return {...view, 'bankStatus': earnings['payoutAccountStatus']};
}, retry: (_, _) => null);

final jobHistoryProvider = FutureProvider.autoDispose<List<_Json>>(
  (ref) async =>
      _list(await ref.watch(backendProvider)!.get('/experts/me/jobs')),
  retry: (_, _) => null,
);

final notificationsProvider = FutureProvider.autoDispose<List<_Json>>((
  ref,
) async {
  final backend = ref.watch(backendProvider)!;
  final list = _list(await backend.get('/notifications'));
  if (list.any((n) => n['read'] != true)) {
    await backend.post('/notifications/read');
  }
  return list;
}, retry: (_, _) => null);

final contactsProvider = FutureProvider.autoDispose<List<_Json>>(
  (ref) async =>
      _list(await ref.watch(backendProvider)!.get('/safety/contacts')),
  retry: (_, _) => null,
);

List<Widget> _waitingOr<T>(
  AsyncValue<T> data,
  VoidCallback retry,
  List<Widget> Function(T value) show,
) => data.when(
  loading: () => const [Center(child: CircularProgressIndicator())],
  error: (e, _) => [
    Text(e is AppException ? e.message : 'Something went wrong'),
    TextButton(onPressed: retry, child: const Text('Try again')),
  ],
  data: show,
);

class VerificationScreen extends ConsumerStatefulWidget {
  const VerificationScreen({super.key});

  @override
  ConsumerState<VerificationScreen> createState() => _VerificationState();
}

class _VerificationState extends ConsumerState<VerificationScreen> {
  final _name = TextEditingController();
  final _phone = TextEditingController();
  final _relation = TextEditingController();
  bool _saving = false;

  @override
  void dispose() {
    _name.dispose();
    _phone.dispose();
    _relation.dispose();
    super.dispose();
  }

  Future<void> _send(Future<Object?> Function(Backend backend) action) async {
    if (_saving) return;
    _saving = true;
    final ok = await guard(context, () async {
      await action(ref.read(backendProvider)!);
    });
    _saving = false;
    if (ok && mounted) {
      _name.clear();
      _phone.clear();
      _relation.clear();
      ref.invalidate(onboardingProvider);
    }
  }

  Future<void> _birthDate() async {
    final now = DateTime.now();
    final picked = await showDatePicker(
      context: context,
      initialDate: DateTime(now.year - 25),
      firstDate: DateTime(now.year - 70),
      lastDate: DateTime(now.year - 18, now.month, now.day),
    );
    if (picked == null) return;
    await _send(
      (b) => b.put('/experts/me/onboarding/date-of-birth', {
        'dateOfBirth': picked.toIso8601String().substring(0, 10),
      }),
    );
  }

  Widget _check(String title, bool done, [String? pending]) => AppRow(
    icon: done ? Icons.check_circle_rounded : Icons.hourglass_empty_rounded,
    title: title,
    subtitle: done ? 'Done' : pending ?? 'Checked by the HerCare team',
    color: done ? AppColors.success : AppColors.lavender,
    fill: done ? AppColors.successSoft : AppColors.softLavender,
  );

  @override
  Widget build(BuildContext context) {
    final data = ref.watch(onboardingProvider);
    return AppPage(
      title: 'Verification status',
      children: _waitingOr(data, () => ref.invalidate(onboardingProvider), (v) {
        final missing = (v['missing'] as List? ?? const []).cast<String>();
        final references = _list(v['references']);
        final bank = v['bankStatus'] as String?;
        return [
          MenuCard(
            children: [
              _check('Approval', v['approved'] == true, 'Not approved yet'),
              _check(
                'Police verification',
                !missing.any((m) => m.contains('POLICE')),
              ),
              _check('Skill check', v['skillAssessed'] == true),
              _check('Training', v['trainingPassed'] == true),
              _check('Address proof', v['addressProofVerified'] == true),
              _check(
                'Payout account',
                bank == 'VERIFIED',
                bank == null
                    ? 'Not added yet'
                    : bank == 'REJECTED'
                    ? 'Rejected. Add it again.'
                    : 'Waiting: no bank check service is connected yet',
              ),
              AppRow(
                icon: Icons.cake_rounded,
                title: 'Date of birth',
                subtitle: v['dateOfBirth'] as String? ?? 'Tap to add',
                onTap: v['dateOfBirth'] == null ? _birthDate : null,
              ),
            ],
          ),
          const SectionTitle('References'),
          for (final r in references) Text('• ${r['name']} (${r['relation']})'),
          TextField(
            controller: _name,
            decoration: const InputDecoration(hintText: 'Name'),
          ),
          const SizedBox(height: 10),
          TextField(
            controller: _phone,
            keyboardType: TextInputType.phone,
            decoration: const InputDecoration(hintText: 'Mobile number'),
          ),
          const SizedBox(height: 10),
          TextField(
            controller: _relation,
            decoration: const InputDecoration(hintText: 'Relation'),
          ),
          const SizedBox(height: 10),
          FilledButton(
            onPressed: () => _send(
              (b) => b.post('/experts/me/onboarding/references', {
                'name': _name.text.trim(),
                'phone': _phone.text.trim(),
                'relation': _relation.text.trim(),
              }),
            ),
            child: const Text('Add reference'),
          ),
        ];
      }),
    );
  }
}

class JobHistoryScreen extends ConsumerWidget {
  const JobHistoryScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final data = ref.watch(jobHistoryProvider);
    return AppPage(
      title: 'Past jobs',
      children: _waitingOr(data, () => ref.invalidate(jobHistoryProvider), (
        jobs,
      ) {
        if (jobs.isEmpty) return const [Text('No finished jobs yet.')];
        return [
          for (final j in jobs)
            Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: AppCard(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '${j['service']} · ₹${j['pay']}',
                      style: const TextStyle(fontWeight: FontWeight.w700),
                    ),
                    Text(
                      '${(j['completedAt'] as String? ?? '').split('T').first}'
                      ' · ${j['durationMinutes']} min · ${j['area']}',
                      style: const TextStyle(color: AppColors.textMuted),
                    ),
                    TextButton(
                      onPressed: () => showDialog<void>(
                        context: context,
                        builder: (_) => _ComplaintDialog(jobId: '${j['id']}'),
                      ),
                      child: const Text('Report a problem'),
                    ),
                  ],
                ),
              ),
            ),
        ];
      }),
    );
  }
}

/// A complaint about a past job. The server decides how long after the job one
/// can still be raised.
class _ComplaintDialog extends ConsumerStatefulWidget {
  const _ComplaintDialog({required this.jobId});

  final String jobId;

  @override
  ConsumerState<_ComplaintDialog> createState() => _ComplaintDialogState();
}

class _ComplaintDialogState extends ConsumerState<_ComplaintDialog> {
  static const _categories = {
    'BEHAVIOUR': 'Behaviour',
    'SAFETY': 'Safety',
    'PAYMENT': 'Payment',
    'SERVICE': 'Service',
    'OTHER': 'Other',
  };

  final _text = TextEditingController();
  String _category = 'BEHAVIOUR';
  bool _sending = false;

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  Future<void> _send() async {
    if (_sending || _text.text.trim().isEmpty) return;
    setState(() => _sending = true);
    final ok = await guard(context, () async {
      await ref.read(backendProvider)!.post(
        '/safety/bookings/${widget.jobId}/complaints',
        {'category': _category, 'description': _text.text.trim()},
      );
    });
    if (!mounted) return;
    if (!ok) {
      setState(() => _sending = false);
      return;
    }
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('Complaint sent to the support team.')),
    );
    Navigator.of(context).pop();
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: const Text('Report a problem'),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Wrap(
              spacing: 8,
              children: [
                for (final entry in _categories.entries)
                  ChoiceChip(
                    label: Text(entry.value),
                    selected: _category == entry.key,
                    onSelected: (_) => setState(() => _category = entry.key),
                  ),
              ],
            ),
            TextField(
              controller: _text,
              maxLength: 1000,
              maxLines: 4,
              decoration: const InputDecoration(labelText: 'What happened?'),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Close'),
        ),
        TextButton(
          onPressed: _sending ? null : _send,
          child: Text(_sending ? 'Sending…' : 'Send complaint'),
        ),
      ],
    );
  }
}

class NotificationsScreen extends ConsumerWidget {
  const NotificationsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final data = ref.watch(notificationsProvider);
    return AppPage(
      title: 'Notifications',
      children: _waitingOr(data, () => ref.invalidate(notificationsProvider), (
        list,
      ) {
        if (list.isEmpty) return const [Text('Nothing yet.')];
        return [
          for (final n in list)
            Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: AppCard(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '${n['title']}',
                      style: const TextStyle(fontWeight: FontWeight.w700),
                    ),
                    Text('${n['body']}'),
                  ],
                ),
              ),
            ),
        ];
      }),
    );
  }
}

class EmergencyContactsScreen extends ConsumerStatefulWidget {
  const EmergencyContactsScreen({super.key});

  @override
  ConsumerState<EmergencyContactsScreen> createState() => _ContactsState();
}

class _ContactsState extends ConsumerState<EmergencyContactsScreen> {
  final _name = TextEditingController();
  final _phone = TextEditingController();
  final _relation = TextEditingController();

  @override
  void dispose() {
    _name.dispose();
    _phone.dispose();
    _relation.dispose();
    super.dispose();
  }

  Future<void> _change(Future<Object?> Function(Backend backend) action) async {
    final ok = await guard(context, () async {
      await action(ref.read(backendProvider)!);
    });
    if (ok && mounted) {
      _name.clear();
      _phone.clear();
      _relation.clear();
      ref.invalidate(contactsProvider);
    }
  }

  @override
  Widget build(BuildContext context) {
    final data = ref.watch(contactsProvider);
    final helpline =
        ref.watch(remoteConfigProvider).value?.emergencyContact ?? '';
    return AppPage(
      title: 'Emergency contacts',
      children: [
        const Text(
          'The safety desk can see these only while your SOS alert is open. '
          'The app does not message or call them by itself.',
          style: TextStyle(color: AppColors.textMuted),
        ),
        if (helpline.isNotEmpty) Text('HerCare safety line: $helpline'),
        const SizedBox(height: 12),
        ..._waitingOr(data, () => ref.invalidate(contactsProvider), (list) {
          return [
            for (final c in list)
              AppRow(
                icon: Icons.person_rounded,
                title: '${c['name']} · ${c['relation']}',
                subtitle: '${c['phone']}',
                trailing: IconButton(
                  tooltip: 'Remove',
                  icon: const Icon(Icons.delete_outline_rounded),
                  onPressed: () =>
                      _change((b) => b.delete('/safety/contacts/${c['id']}')),
                ),
              ),
            if (list.length < 2) ...[
              TextField(
                controller: _name,
                decoration: const InputDecoration(hintText: 'Name'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: _phone,
                keyboardType: TextInputType.phone,
                decoration: const InputDecoration(hintText: 'Mobile number'),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: _relation,
                decoration: const InputDecoration(hintText: 'Relation'),
              ),
              const SizedBox(height: 10),
              FilledButton(
                onPressed: () => _change(
                  (b) => b.post('/safety/contacts', {
                    'name': _name.text.trim(),
                    'phone': _phone.text.trim(),
                    'relation': _relation.text.trim(),
                  }),
                ),
                child: const Text('Add contact'),
              ),
            ],
          ];
        }),
      ],
    );
  }
}
