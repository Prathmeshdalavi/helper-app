import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/ui.dart';
import '../../auth/data/session.dart';

const _title = TextStyle(fontSize: 20, fontWeight: FontWeight.w700);
const _muted = TextStyle(
  fontSize: 13.5,
  color: AppColors.textMuted,
  height: 1.4,
);

Future<void> showBlockedCustomers(BuildContext context) =>
    showAppSheet<void>(context, builder: (_) => const _BlockedSheet());

Future<void> showAgreements(BuildContext context) =>
    showAppSheet<void>(context, builder: (_) => const _AgreementsSheet());

Future<void> showYourData(BuildContext context) =>
    showAppSheet<void>(context, builder: (_) => const _DataSheet());

class _BlockedSheet extends ConsumerStatefulWidget {
  const _BlockedSheet();

  @override
  ConsumerState<_BlockedSheet> createState() => _BlockedState();
}

class _BlockedState extends ConsumerState<_BlockedSheet> {
  List<Map<String, dynamic>>? _blocked;
  String? _problem;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      final list =
          await ref.read(backendProvider)!.get('/safety/blocks') as List;
      if (mounted) setState(() => _blocked = list.cast());
    } on AppException catch (e) {
      if (mounted) setState(() => _problem = e.message);
    }
  }

  Future<void> _unblock(String id) async {
    final ok = await guard(
      context,
      () => ref.read(backendProvider)!.delete('/safety/blocks/$id'),
    );
    if (ok) await _load();
  }

  @override
  Widget build(BuildContext context) {
    final blocked = _blocked;
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 18, 20, 24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text('Blocked customers', style: _title),
          const SizedBox(height: 12),
          if (_problem != null)
            Text(_problem!, style: _muted)
          else if (blocked == null)
            const Center(child: CircularProgressIndicator())
          else if (blocked.isEmpty)
            const Text('You have not blocked anyone.', style: _muted)
          else
            for (final b in blocked)
              ListTile(
                contentPadding: EdgeInsets.zero,
                title: Text(
                  (b['name'] as String?)?.isNotEmpty == true
                      ? b['name'] as String
                      : 'Customer',
                ),
                trailing: TextButton(
                  onPressed: () => _unblock(b['userId'] as String),
                  child: const Text('Unblock'),
                ),
              ),
        ],
      ),
    );
  }
}

class _AgreementsSheet extends ConsumerWidget {
  const _AgreementsSheet();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return FutureBuilder<Object?>(
      future: ref.read(backendProvider)!.get('/safety/consents'),
      builder: (context, snap) {
        final list = (snap.data as List?)?.cast<Map<String, dynamic>>();
        return Padding(
          padding: const EdgeInsets.fromLTRB(20, 18, 20, 24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text('Your agreements', style: _title),
              const SizedBox(height: 12),
              if (snap.hasError)
                const Text('Could not load. Try again later.', style: _muted)
              else if (list == null)
                const Center(child: CircularProgressIndicator())
              else if (list.isEmpty)
                const Text(
                  'No agreement has been recorded for you yet. When our terms '
                  'or privacy policy change, you will be asked here.',
                  style: _muted,
                )
              else
                for (final c in list)
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    title: Text(
                      c['document'] == 'terms'
                          ? 'Terms of use'
                          : c['document'] == 'privacy'
                          ? 'Privacy policy'
                          : '${c['document']}',
                    ),
                    subtitle: Text('Version ${c['version']} accepted'),
                  ),
            ],
          ),
        );
      },
    );
  }
}

class _DataSheet extends ConsumerStatefulWidget {
  const _DataSheet();

  @override
  ConsumerState<_DataSheet> createState() => _DataState();
}

class _DataState extends ConsumerState<_DataSheet> {
  final _otp = TextEditingController();
  String? _export;
  List<String>? _blockers;
  bool _codeSent = false;
  bool _busy = false;

  @override
  void dispose() {
    _otp.dispose();
    super.dispose();
  }

  static String _reason(String code) => switch (code) {
    'OPEN_BOOKING' => 'You have a job that is not finished yet.',
    'WALLET_BALANCE' =>
      'Your wallet still has money. Ask support to return it first.',
    'UNPAID_EARNINGS' => 'You have earnings that are not paid out yet.',
    'PAYOUT_IN_PROGRESS' => 'A payout is still being processed.',
    'PAYMENT_IN_PROGRESS' => 'A payment is still being processed.',
    'REFUND_IN_PROGRESS' => 'A refund is still being processed.',
    'OPEN_COMPLAINT' => 'A complaint is still open.',
    'OPEN_SAFETY_CASE' ||
    'OPEN_INCIDENT' => 'A safety report is still being looked into.',
    _ => 'Something is still open on your account ($code).',
  };

  Future<void> _download() async {
    setState(() => _busy = true);
    String? text;
    await guard(context, () async {
      final data = await ref.read(backendProvider)!.get('/users/me/export');
      text = const JsonEncoder.withIndent('  ').convert(data);
    });
    if (mounted) {
      setState(() {
        _busy = false;
        _export = text;
      });
    }
  }

  Future<void> _check() async {
    setState(() => _busy = true);
    List<String>? blockers;
    await guard(context, () async {
      final r =
          await ref.read(backendProvider)!.get('/users/me/deletion')
              as Map<String, dynamic>;
      blockers = (r['blockers'] as List).cast<String>();
    });
    if (!mounted) return;
    setState(() {
      _busy = false;
      _blockers = blockers;
    });
  }

  Future<void> _sendCode() async {
    setState(() => _busy = true);
    final phone = ref.read(sessionProvider).phone;
    final ok = await guard(
      context,
      () => ref.read(backendProvider)!.post('/auth/send-otp', {'phone': phone}),
    );
    if (mounted) {
      setState(() {
        _busy = false;
        _codeSent = ok;
      });
    }
  }

  Future<void> _delete() async {
    final code = _otp.text.trim();
    if (code.isEmpty) return;
    setState(() => _busy = true);
    final ok = await guard(
      context,
      () =>
          ref.read(backendProvider)!.post('/users/me/deletion', {'otp': code}),
    );
    if (!mounted) return;
    setState(() => _busy = false);
    if (ok) {
      // Signing out returns to the sign-in screen (see CustomerApp).
      ref.read(sessionProvider.notifier).signOut();
      Navigator.of(context).pop();
    }
  }

  @override
  Widget build(BuildContext context) {
    final bottom = MediaQuery.viewInsetsOf(context).bottom;
    final blockers = _blockers;
    return SingleChildScrollView(
      padding: EdgeInsets.fromLTRB(20, 18, 20, 24 + bottom),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text('Your data', style: _title),
          const SizedBox(height: 14),
          const Text(
            'Download a copy',
            style: TextStyle(fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 4),
          const Text(
            'Your profile, documents list, jobs and earnings history as text. '
            'It can be asked for a few times a day.',
            style: _muted,
          ),
          const SizedBox(height: 10),
          if (_export == null)
            OutlinedButton(
              onPressed: _busy ? null : _download,
              child: const Text('Get my data'),
            )
          else ...[
            Container(
              height: 120,
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: const Color(0xFFF6F6F7),
                borderRadius: BorderRadius.circular(12),
              ),
              child: SingleChildScrollView(
                child: SelectableText(
                  _export!,
                  style: const TextStyle(fontSize: 11, fontFamily: 'monospace'),
                ),
              ),
            ),
            const SizedBox(height: 8),
            OutlinedButton(
              onPressed: () async {
                await Clipboard.setData(ClipboardData(text: _export!));
                if (context.mounted) toast(context, 'Copied.');
              },
              child: const Text('Copy'),
            ),
          ],
          const SizedBox(height: 22),
          const Text(
            'Delete my account',
            style: TextStyle(fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 4),
          const Text(
            'This removes your personal details and cannot be undone. Records '
            'we must keep for payments are kept without your name.',
            style: _muted,
          ),
          const SizedBox(height: 10),
          if (blockers == null)
            OutlinedButton(
              onPressed: _busy ? null : _check,
              child: const Text('Check if I can delete'),
            )
          else if (blockers.isNotEmpty) ...[
            for (final b in blockers)
              Padding(
                padding: const EdgeInsets.only(bottom: 4),
                child: Text('• ${_reason(b)}', style: _muted),
              ),
          ] else if (!_codeSent)
            OutlinedButton(
              onPressed: _busy ? null : _sendCode,
              child: const Text('Send me a code'),
            )
          else ...[
            TextField(
              controller: _otp,
              keyboardType: TextInputType.number,
              decoration: const InputDecoration(hintText: 'Code we sent you'),
            ),
            const SizedBox(height: 10),
            FilledButton(
              onPressed: _busy ? null : _delete,
              child: Text(_busy ? 'Please wait…' : 'Confirm deletion'),
            ),
          ],
        ],
      ),
    );
  }
}
