import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/config/remote_config.dart';
import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/premium.dart';
import '../data/booking_store.dart';
import '../data/payments.dart';
import '../domain/booking.dart';
import 'visit_safety.dart';

/// What a customer can do about one visit beyond paying and cancelling. Shown
/// only with a server; the server decides whether each action is allowed.
List<Widget> visitActionRows(BuildContext context, Booking b) {
  final assigned = b.expert != null;
  final onSite =
      b.status == BookingStatus.arrived ||
      b.status == BookingStatus.inProgress ||
      b.status == BookingStatus.aboutToEnd;
  final done = b.status == BookingStatus.completed;
  final config =
      ProviderScope.containerOf(context).read(remoteConfigProvider).value ??
      const RemoteConfig();
  return [
    if (b.isActive && assigned && config.flag('chat'))
      ListRow(
        icon: Icons.chat_bubble_outline_rounded,
        title: 'Chat with your expert',
        subtitle: 'Messages for this visit only',
        onTap: () => showPremiumSheet<void>(
          context,
          builder: (_) => ChatSheet(bookingId: b.id),
        ),
      ),
    if (b.isActive && config.flag('visit-sharing'))
      ListRow(
        icon: Icons.share_location_outlined,
        title: 'Share this visit',
        subtitle: 'Let someone you trust follow it',
        onTap: () => showPremiumSheet<void>(
          context,
          builder: (_) => ShareVisitSheet(bookingId: b.id),
        ),
      ),
    if (b.isActive && assigned)
      ListRow(
        icon: Icons.shield_outlined,
        title: 'I don’t feel safe',
        subtitle: 'Alert the HerCare safety desk',
        onTap: () => _confirmUnsafe(context, b),
      ),
    if (b.serverStatus == 'ASSIGNED' && !onSite)
      ListRow(
        icon: Icons.person_off_outlined,
        title: 'Expert has not arrived',
        subtitle: 'Ask for a replacement or a refund',
        onTap: () => _noShow(context, b),
      ),
    if (done && assigned)
      ListRow(
        icon: Icons.volunteer_activism_outlined,
        title: 'Tip your expert',
        subtitle: 'Goes to the expert',
        onTap: () => showPremiumSheet<void>(
          context,
          builder: (_) => _TipSheet(booking: b),
        ),
      ),
    if (done || b.status == BookingStatus.cancelled)
      ListRow(
        icon: Icons.receipt_long_outlined,
        title: 'Receipt',
        subtitle: 'Amounts recorded for this visit',
        onTap: () => showPremiumSheet<void>(
          context,
          builder: (_) => _ReceiptSheet(bookingId: b.id),
        ),
      ),
    if (assigned)
      ListRow(
        icon: Icons.block_outlined,
        title: 'Block this expert',
        subtitle: 'You will not be matched with them again',
        onTap: () => confirmBlock(context, b.id),
      ),
    ListRow(
      icon: Icons.report_gmailerrorred_outlined,
      title: 'Report a problem',
      subtitle: 'Raise a complaint about this visit',
      onTap: () => showPremiumSheet<void>(
        context,
        builder: (_) => _ComplaintSheet(booking: b),
      ),
    ),
  ];
}

Future<void> _confirmUnsafe(BuildContext context, Booking b) async {
  final container = ProviderScope.containerOf(context);
  final yes = await showDialog<bool>(
    context: context,
    builder: (dialog) => AlertDialog(
      title: const Text('Alert the safety desk?'),
      content: const Text(
        'This records an urgent alert for our safety desk. If you are in '
        'danger, call 112 now: the app does not call anyone for you.',
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(dialog).pop(false),
          child: const Text('Not now'),
        ),
        TextButton(
          onPressed: () => Navigator.of(dialog).pop(true),
          child: const Text('Send alert'),
        ),
      ],
    ),
  );
  if (yes != true || !context.mounted) return;
  final ok = await guard(context, () async {
    await container.read(backendProvider)!.post(
      '/safety/bookings/${b.id}/check-in',
      {'safe': false},
    );
  });
  if (ok && context.mounted) {
    toast(context, 'Alert recorded. Call 112 if you are in danger.');
  }
}

Future<void> _noShow(BuildContext context, Booking b) async {
  final store = ProviderScope.containerOf(context)
      .read(bookingStoreProvider.notifier);
  final replace = await showDialog<bool>(
    context: context,
    builder: (dialog) => AlertDialog(
      title: const Text('Expert has not arrived'),
      content: const Text('What should we do?'),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(dialog).pop(false),
          child: const Text('Refund me'),
        ),
        TextButton(
          onPressed: () => Navigator.of(dialog).pop(true),
          child: const Text('Send someone else'),
        ),
      ],
    ),
  );
  if (replace == null || !context.mounted) return;
  final reported = await guard(
    context,
    () => store.reportNoShow(b.id, replace: replace),
  );
  if (reported && context.mounted) await offerNoShowPhotos(context, b.id);
}

class _TipSheet extends ConsumerStatefulWidget {
  const _TipSheet({required this.booking});

  final Booking booking;

  @override
  ConsumerState<_TipSheet> createState() => _TipSheetState();
}

class _TipSheetState extends ConsumerState<_TipSheet> {
  int? _amount;
  bool _paying = false;
  String _key = Backend.newKey();

  Future<void> _pay() async {
    final amount = _amount;
    if (amount == null || _paying) return;
    setState(() => _paying = true);
    var paid = false;
    final ok = await guard(context, () async {
      final backend = ref.read(backendProvider)!;
      final result = await backend.post('/bookings/${widget.booking.id}/tip', {
        'amount': amount,
        'payment': paymentBody(ref.read(paymentMethodProvider)),
      }, _key) as Map<String, dynamic>;
      paid = await settlePayment(backend, result);
    });
    if (!mounted) return;
    if (ok && paid) {
      toast(context, 'Thank you. ${rupees(amount)} tip paid.');
      Navigator.of(context).pop();
      return;
    }
    if (ok) {
      _key = Backend.newKey();
      toast(context, 'Payment failed. Please try again.');
    }
    setState(() => _paying = false);
  }

  @override
  Widget build(BuildContext context) {
    final config =
        ref.watch(remoteConfigProvider).value ?? const RemoteConfig();
    final choices = {
      for (final a in [20, 50, 100]) a.clamp(config.tipMin, config.tipMax),
    };
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 18, 20, 24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'Tip your expert',
            style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 14),
          Wrap(
            spacing: 8,
            children: [
              for (final a in choices)
                ChoiceChip(
                  label: Text(rupees(a)),
                  selected: _amount == a,
                  onSelected: (_) => setState(() {
                    _amount = a;
                    _key = Backend.newKey();
                  }),
                ),
            ],
          ),
          const SizedBox(height: 18),
          PrimaryButton(
            label: _paying ? 'Paying…' : 'Pay tip',
            onPressed: _amount == null ? null : _pay,
          ),
        ],
      ),
    );
  }
}

final _receiptProvider = FutureProvider.autoDispose
    .family<Map<String, dynamic>, String>(
      (ref, id) async =>
          await ref.watch(backendProvider)!.get('/bookings/$id/receipt')
              as Map<String, dynamic>,
      retry: (_, _) => null,
    );

class _ReceiptSheet extends ConsumerWidget {
  const _ReceiptSheet({required this.bookingId});

  final String bookingId;

  /// "platformFee" becomes "Platform fee".
  static String _label(String key) {
    final words = key.replaceAllMapped(
      RegExp('[A-Z]'),
      (m) => ' ${m[0]!.toLowerCase()}',
    );
    return words[0].toUpperCase() + words.substring(1);
  }

  /// The server's receipt as lines of text, whatever it contains.
  static List<(String, String)> _lines(Object? value, String label) =>
      switch (value) {
        null => const [],
        final Map<String, dynamic> m => [
          for (final e in m.entries) ..._lines(e.value, _label(e.key)),
        ],
        final List<dynamic> l => [for (final v in l) ..._lines(v, label)],
        _ => [(label, '$value')],
      };

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final data = ref.watch(_receiptProvider(bookingId));
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(20, 18, 20, 24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'Receipt',
            style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 12),
          ...data.when(
            loading: () => const [Center(child: CircularProgressIndicator())],
            error: (e, _) => [
              Text(e is AppException ? e.message : 'Receipt is not available.'),
            ],
            data: (receipt) => [
              for (final (label, value) in _lines(receipt, ''))
                Padding(
                  padding: const EdgeInsets.only(bottom: 8),
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Expanded(
                        child: Text(
                          label,
                          style: const TextStyle(color: AppInk.muted),
                        ),
                      ),
                      const SizedBox(width: 12),
                      Flexible(child: Text(value)),
                    ],
                  ),
                ),
            ],
          ),
        ],
      ),
    );
  }
}

class _ComplaintSheet extends ConsumerStatefulWidget {
  const _ComplaintSheet({required this.booking});

  final Booking booking;

  @override
  ConsumerState<_ComplaintSheet> createState() => _ComplaintSheetState();
}

class _ComplaintSheetState extends ConsumerState<_ComplaintSheet> {
  static const _categories = {
    'SERVICE': 'Service',
    'BEHAVIOUR': 'Behaviour',
    'SAFETY': 'Safety',
    'PAYMENT': 'Payment',
    'OTHER': 'Other',
  };

  final _text = TextEditingController();
  String _category = 'SERVICE';
  bool _sending = false;

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  Future<void> _send() async {
    if (_sending) return;
    if (_text.text.trim().isEmpty) {
      toast(context, 'Tell us what happened.');
      return;
    }
    setState(() => _sending = true);
    final ok = await guard(context, () async {
      await ref.read(backendProvider)!.post(
        '/safety/bookings/${widget.booking.id}/complaints',
        {'category': _category, 'description': _text.text.trim()},
      );
    });
    if (!mounted) return;
    if (!ok) {
      setState(() => _sending = false);
      return;
    }
    toast(context, 'Complaint sent. Our team will look into it.');
    Navigator.of(context).pop();
  }

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
      padding: EdgeInsets.fromLTRB(
        20,
        18,
        20,
        24 + MediaQuery.viewInsetsOf(context).bottom,
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'Report a problem',
            style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            children: [
              for (final c in _categories.entries)
                ChoiceChip(
                  label: Text(c.value),
                  selected: _category == c.key,
                  onSelected: (_) => setState(() => _category = c.key),
                ),
            ],
          ),
          TextField(
            controller: _text,
            maxLength: 1000,
            maxLines: 3,
            decoration: const InputDecoration(labelText: 'What happened?'),
          ),
          const SizedBox(height: 10),
          PrimaryButton(
            label: _sending ? 'Sending…' : 'Send complaint',
            onPressed: _send,
          ),
        ],
      ),
    );
  }
}
