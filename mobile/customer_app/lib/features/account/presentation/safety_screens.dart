import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/config/remote_config.dart';
import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/premium.dart';

typedef _Json = Map<String, dynamic>;

List<_Json> _list(Object? data) => (data as List? ?? const []).cast<_Json>();

final contactsProvider = FutureProvider.autoDispose<List<_Json>>(
  (ref) async =>
      _list(await ref.watch(backendProvider)!.get('/safety/contacts')),
  retry: (_, _) => null,
);

/// Marks everything read after showing it.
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

String _message(Object error) =>
    error is AppException ? error.message : 'Something went wrong';

Widget _failure(Object error, VoidCallback retry) => Center(
  child: Padding(
    padding: const EdgeInsets.all(24),
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(_message(error), textAlign: TextAlign.center),
        TextButton(onPressed: retry, child: const Text('Try again')),
      ],
    ),
  ),
);

class NotificationsScreen extends ConsumerWidget {
  const NotificationsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final data = ref.watch(notificationsProvider);
    return PremiumScope(
      child: Scaffold(
        appBar: AppBar(title: const Text('Notifications')),
        body: RefreshIndicator(
          onRefresh: () => ref.refresh(notificationsProvider.future),
          child: data.when(
            loading: () => const Center(child: CircularProgressIndicator()),
            error: (e, _) =>
                _failure(e, () => ref.invalidate(notificationsProvider)),
            data: (list) => ListView(
              padding: const EdgeInsets.all(16),
              children: [
                if (list.isEmpty) const Text('Nothing yet.'),
                for (final n in list)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 10),
                    child: AppCard(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            n['title'] as String? ?? '',
                            style: TextStyle(
                              fontWeight: n['read'] == true
                                  ? FontWeight.w500
                                  : FontWeight.w700,
                            ),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            n['body'] as String? ?? '',
                            style: const TextStyle(
                              fontSize: 13,
                              color: AppInk.muted,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Up to two people the safety desk can ring if you raise an alert.
class EmergencyContactsScreen extends ConsumerStatefulWidget {
  const EmergencyContactsScreen({super.key});

  @override
  ConsumerState<EmergencyContactsScreen> createState() =>
      _EmergencyContactsState();
}

class _EmergencyContactsState extends ConsumerState<EmergencyContactsScreen> {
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

  Future<void> _add() async {
    if (_saving) return;
    setState(() => _saving = true);
    final ok = await guard(context, () async {
      await ref.read(backendProvider)!.post('/safety/contacts', {
        'name': _name.text.trim(),
        'phone': _phone.text.trim(),
        'relation': _relation.text.trim(),
      });
    });
    if (!mounted) return;
    setState(() => _saving = false);
    if (ok) {
      _name.clear();
      _phone.clear();
      _relation.clear();
      ref.invalidate(contactsProvider);
    }
  }

  Future<void> _remove(String id) async {
    await guard(context, () async {
      await ref.read(backendProvider)!.delete('/safety/contacts/$id');
    });
    if (mounted) ref.invalidate(contactsProvider);
  }

  @override
  Widget build(BuildContext context) {
    final data = ref.watch(contactsProvider);
    final helpline =
        ref.watch(remoteConfigProvider).value?.emergencyContact ?? '';
    return PremiumScope(
      child: Scaffold(
        appBar: AppBar(title: const Text('Emergency contacts')),
        body: data.when(
          loading: () => const Center(child: CircularProgressIndicator()),
          error: (e, _) => _failure(e, () => ref.invalidate(contactsProvider)),
          data: (list) => ListView(
            padding: const EdgeInsets.all(16),
            children: [
              const Text(
                'Our safety desk can see these only while your safety alert '
                'is open. The app does not message or call them by itself.',
                style: TextStyle(fontSize: 13, color: AppInk.muted),
              ),
              if (helpline.isNotEmpty) ...[
                const SizedBox(height: 8),
                Text('HerCare safety line: $helpline'),
              ],
              const SizedBox(height: 14),
              for (final c in list)
                ListTile(
                  contentPadding: EdgeInsets.zero,
                  title: Text('${c['name']} · ${c['relation']}'),
                  subtitle: Text('${c['phone']}'),
                  trailing: IconButton(
                    tooltip: 'Remove',
                    icon: const Icon(Icons.delete_outline_rounded),
                    onPressed: () => _remove('${c['id']}'),
                  ),
                ),
              if (list.length < 2) ...[
                TextField(
                  controller: _name,
                  decoration: const InputDecoration(labelText: 'Name'),
                ),
                TextField(
                  controller: _phone,
                  keyboardType: TextInputType.phone,
                  maxLength: 10,
                  decoration: const InputDecoration(
                    labelText: 'Mobile number',
                    counterText: '',
                  ),
                ),
                TextField(
                  controller: _relation,
                  decoration: const InputDecoration(labelText: 'Relation'),
                ),
                const SizedBox(height: 14),
                PrimaryButton(
                  label: _saving ? 'Saving…' : 'Add contact',
                  onPressed: _add,
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}
