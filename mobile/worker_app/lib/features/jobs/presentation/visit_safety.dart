import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/config/remote_config.dart';
import '../../../core/media/photo_picker.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/ui.dart';

/// Messages between the expert and the customer, while a job is on.
/// The server decides when chat is open and whether it is switched on; the
/// messages are fetched every few seconds (no live connection yet).
class ChatSheet extends ConsumerStatefulWidget {
  const ChatSheet({super.key, required this.bookingId});

  final String bookingId;

  @override
  ConsumerState<ChatSheet> createState() => _ChatSheetState();
}

class _ChatSheetState extends ConsumerState<ChatSheet> {
  final _text = TextEditingController();
  final _scroll = ScrollController();
  List<Map<String, dynamic>> _messages = const [];
  Timer? _poll;
  bool _sending = false;
  String? _problem;

  @override
  void initState() {
    super.initState();
    _load();
    _poll = Timer.periodic(const Duration(seconds: 5), (_) => _load());
  }

  @override
  void dispose() {
    _poll?.cancel();
    _text.dispose();
    _scroll.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    try {
      final list =
          await ref
                  .read(backendProvider)!
                  .get('/chat/${widget.bookingId}/messages')
              as List;
      if (!mounted) return;
      setState(() {
        _messages = list.cast<Map<String, dynamic>>();
        _problem = null;
      });
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (_scroll.hasClients) {
          _scroll.jumpTo(_scroll.position.maxScrollExtent);
        }
      });
    } on Object catch (e) {
      if (mounted) setState(() => _problem = _words(e));
    }
  }

  Future<void> _send() async {
    final body = _text.text.trim();
    if (body.isEmpty || _sending) return;
    setState(() => _sending = true);
    final ok = await guard(
      context,
      () => ref.read(backendProvider)!.post(
        '/chat/${widget.bookingId}/messages',
        {'body': body},
      ),
    );
    if (!mounted) return;
    setState(() => _sending = false);
    if (ok) {
      _text.clear();
      await _load();
    }
  }

  static String _words(Object e) =>
      e.toString().contains('NETWORK') ? 'You are offline.' : 'Could not load.';

  @override
  Widget build(BuildContext context) {
    final chatOn =
        (ref.watch(remoteConfigProvider).value ?? const RemoteConfig()).flag(
          'chat',
        );
    final bottom = MediaQuery.viewInsetsOf(context).bottom;
    return Padding(
      padding: EdgeInsets.fromLTRB(20, 18, 20, 18 + bottom),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'Chat with the customer',
            style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 4),
          const Text(
            'For this visit only. Never share payment details or OTPs.',
            style: TextStyle(fontSize: 12.5, color: AppColors.textMuted),
          ),
          const SizedBox(height: 12),
          // Flexible so the list gives way when the keyboard is open.
          Flexible(
            child: SizedBox(
              height: 260,
              child: _messages.isEmpty
                  ? Center(
                      child: Text(
                        _problem ?? 'No messages yet.',
                        style: const TextStyle(color: AppColors.textMuted),
                      ),
                    )
                  : ListView(
                      controller: _scroll,
                      children: [
                        for (final m in _messages)
                          Align(
                            alignment: m['mine'] == true
                                ? Alignment.centerRight
                                : Alignment.centerLeft,
                            child: Container(
                              margin: const EdgeInsets.symmetric(vertical: 3),
                              padding: const EdgeInsets.symmetric(
                                horizontal: 12,
                                vertical: 8,
                              ),
                              constraints: const BoxConstraints(maxWidth: 260),
                              decoration: BoxDecoration(
                                color: m['mine'] == true
                                    ? AppColors.lavender
                                    : const Color(0xFFF1F1F3),
                                borderRadius: BorderRadius.circular(14),
                              ),
                              child: Text(
                                m['body'] as String,
                                style: TextStyle(
                                  color: m['mine'] == true
                                      ? Colors.white
                                      : Colors.black87,
                                ),
                              ),
                            ),
                          ),
                      ],
                    ),
            ),
          ),
          const SizedBox(height: 10),
          if (!chatOn)
            const Text(
              'Chat is switched off for now.',
              style: TextStyle(color: AppColors.textMuted),
            )
          else
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: _text,
                    maxLength: 1000,
                    maxLines: 3,
                    minLines: 1,
                    textInputAction: TextInputAction.send,
                    onSubmitted: (_) => _send(),
                    decoration: const InputDecoration(
                      hintText: 'Write a message',
                      counterText: '',
                    ),
                  ),
                ),
                IconButton(
                  onPressed: _sending ? null : _send,
                  icon: const Icon(Icons.send_rounded),
                ),
              ],
            ),
        ],
      ),
    );
  }
}

/// A code a trusted person can use to follow this visit. There is no web page
/// for it yet, so the code is copied and sent by the customer.
class ShareVisitSheet extends ConsumerStatefulWidget {
  const ShareVisitSheet({super.key, required this.bookingId});

  final String bookingId;

  @override
  ConsumerState<ShareVisitSheet> createState() => _ShareVisitSheetState();
}

class _ShareVisitSheetState extends ConsumerState<ShareVisitSheet> {
  String? _token;
  String? _expires;
  bool _busy = false;

  Future<void> _create() async {
    setState(() => _busy = true);
    Map<String, dynamic>? made;
    await guard(context, () async {
      made =
          await ref
                  .read(backendProvider)!
                  .post('/safety/bookings/${widget.bookingId}/share')
              as Map<String, dynamic>;
    });
    if (!mounted) return;
    setState(() {
      _busy = false;
      _token = made?['token'] as String?;
      _expires = made?['expiresAt'] as String?;
    });
  }

  Future<void> _stop() async {
    setState(() => _busy = true);
    final ok = await guard(
      context,
      () => ref
          .read(backendProvider)!
          .delete('/safety/bookings/${widget.bookingId}/share'),
    );
    if (!mounted) return;
    setState(() {
      _busy = false;
      if (ok) _token = null;
    });
    if (ok) toast(context, 'Sharing stopped.');
  }

  @override
  Widget build(BuildContext context) {
    final token = _token;
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 18, 20, 24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'Share this job',
            style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 8),
          const Text(
            'Someone you trust can follow when the job starts and ends, and your '
            'first name and live position while it is on. '
            'They do not see your phone number. Send the code only '
            'to people you trust.',
            style: TextStyle(
              fontSize: 13.5,
              color: AppColors.textMuted,
              height: 1.4,
            ),
          ),
          const SizedBox(height: 16),
          if (token == null)
            _Wide(
              label: _busy ? 'Please wait…' : 'Create a sharing code',
              onPressed: _busy ? null : _create,
            )
          else ...[
            SelectableText(
              token,
              style: const TextStyle(
                fontSize: 15,
                fontWeight: FontWeight.w700,
                letterSpacing: 0.5,
              ),
            ),
            if (_expires != null)
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text(
                  'Works until ${_expires!.substring(0, 16).replaceFirst('T', ' ')} UTC',
                  style: const TextStyle(
                    fontSize: 12,
                    color: AppColors.textMuted,
                  ),
                ),
              ),
            const SizedBox(height: 14),
            Row(
              children: [
                Expanded(
                  child: OutlinedButton(
                    onPressed: () async {
                      await Clipboard.setData(ClipboardData(text: token));
                      if (context.mounted) toast(context, 'Code copied.');
                    },
                    child: const Text('Copy code'),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: OutlinedButton(
                    onPressed: _busy ? null : _stop,
                    child: const Text('Stop sharing'),
                  ),
                ),
              ],
            ),
          ],
        ],
      ),
    );
  }
}

/// Stops this customer being matched with you again.
Future<void> confirmBlock(BuildContext context, String bookingId) async {
  final container = ProviderScope.containerOf(context);
  final reason = TextEditingController();
  final yes = await showDialog<bool>(
    context: context,
    builder: (dialog) => AlertDialog(
      title: const Text('Block this customer?'),
      content: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          const Text(
            'You will not be matched with her again. You can undo this under '
            'Profile.',
          ),
          const SizedBox(height: 10),
          TextField(
            controller: reason,
            maxLength: 200,
            decoration: const InputDecoration(hintText: 'Reason (optional)'),
          ),
        ],
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(dialog).pop(false),
          child: const Text('Cancel'),
        ),
        TextButton(
          onPressed: () => Navigator.of(dialog).pop(true),
          child: const Text('Block'),
        ),
      ],
    ),
  );
  final why = reason.text.trim();
  if (yes != true || !context.mounted) return;
  final ok = await guard(
    context,
    () => container.read(backendProvider)!.post(
      '/safety/bookings/$bookingId/block',
      {'reason': why},
    ),
  );
  if (ok && context.mounted) toast(context, 'Customer blocked.');
}

/// After a no-show report: up to three photos as evidence. Optional.
Future<void> offerNoShowPhotos(BuildContext context, String bookingId) async {
  final container = ProviderScope.containerOf(context);
  for (var sent = 0; sent < 3; sent++) {
    if (!context.mounted) return;
    final more = await showDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(sent == 0 ? 'Add a photo?' : 'Add another photo?'),
        content: const Text(
          'A photo of the doorway or the street can help us look into this. '
          'It is optional.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialog).pop(false),
            child: Text(sent == 0 ? 'No thanks' : 'Done'),
          ),
          TextButton(
            onPressed: () => Navigator.of(dialog).pop(true),
            child: const Text('Take photo'),
          ),
        ],
      ),
    );
    if (more != true || !context.mounted) return;
    final photo = await container.read(photoPickerProvider)();
    if (photo == null || !context.mounted) return;
    final ok = await guard(
      context,
      () => container
          .read(backendProvider)!
          .post(
            '/experts/me/jobs/$bookingId/customer-no-show/photos',
            photoForm(photo),
          ),
    );
    if (!ok) return;
  }
}

/// While a visit is on, and only when the server turns it on, asks every few
/// minutes whether the customer is safe. "No" alerts the safety desk.
class SafetyCheckInPrompt extends ConsumerStatefulWidget {
  const SafetyCheckInPrompt({super.key, required this.bookingId});

  final String bookingId;

  @override
  ConsumerState<SafetyCheckInPrompt> createState() => _SafetyCheckInState();
}

class _SafetyCheckInState extends ConsumerState<SafetyCheckInPrompt> {
  Timer? _timer;
  int? _every;
  bool _asking = false;

  void _schedule(int? minutes) {
    if (minutes == _every) return;
    _every = minutes;
    _timer?.cancel();
    if (minutes == null || minutes < 1) return;
    _timer = Timer.periodic(Duration(minutes: minutes), (_) => _ask());
  }

  Future<void> _ask() async {
    if (_asking || !mounted) return;
    _asking = true;
    final safe = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (dialog) => AlertDialog(
        title: const Text('Are you safe?'),
        content: const Text(
          'A quick check during your job. If you need help, tell us and '
          'call 112.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialog).pop(false),
            child: const Text('I need help'),
          ),
          TextButton(
            onPressed: () => Navigator.of(dialog).pop(true),
            child: const Text('I am safe'),
          ),
        ],
      ),
    );
    _asking = false;
    if (safe == null || !mounted) return;
    final ok = await guard(
      context,
      () => ref.read(backendProvider)!.post(
        '/safety/bookings/${widget.bookingId}/check-in',
        {'safe': safe},
      ),
    );
    if (ok && !safe && mounted) {
      toast(context, 'Alert recorded. Call 112 if you are in danger.');
    }
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    _schedule(ref.watch(remoteConfigProvider).value?.safetyCheckInMinutes);
    return const SizedBox.shrink();
  }
}

class _Wide extends StatelessWidget {
  const _Wide({required this.label, required this.onPressed});

  final String label;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) =>
      FilledButton(onPressed: onPressed, child: Text(label));
}
