import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../core/config/remote_config.dart';
import '../core/errors/app_exception.dart';
import '../core/network/backend.dart';
import '../features/auth/data/session.dart';
import 'app_theme.dart';

/// Terms and privacy versions this person has not accepted yet. Empty unless
/// the Admin Dashboard has published a version.
final missingConsentsProvider = FutureProvider<List<(String, String)>>((
  ref,
) async {
  final backend = ref.watch(backendProvider);
  final config = ref.watch(remoteConfigProvider).value;
  if (backend == null ||
      config == null ||
      !ref.watch(sessionProvider.select((s) => s.signedIn))) {
    return const [];
  }
  final wanted = <(String, String)>[
    if (config.termsVersion.isNotEmpty) ('terms', config.termsVersion),
    if (config.privacyVersion.isNotEmpty) ('privacy', config.privacyVersion),
  ];
  if (wanted.isEmpty) return const [];
  final given = {
    for (final c in (await backend.get('/safety/consents') as List))
      '${(c as Map)['document']}:${c['version']}',
  };
  return [
    for (final w in wanted)
      if (!given.contains('${w.$1}:${w.$2}')) w,
  ];
}, retry: (_, _) => null);

/// Shown instead of the app while new work is paused and no visit is under way.
class MaintenanceScreen extends StatelessWidget {
  const MaintenanceScreen({super.key, required this.contact});

  final String contact;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: Center(
        child: Padding(
          padding: const EdgeInsets.all(32),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(
                Icons.build_circle_outlined,
                size: 56,
                color: AppColors.lavender,
              ),
              const SizedBox(height: 18),
              const Text(
                'We are making HerCare better',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 8),
              const Text(
                'New work is paused for a short while. Please come back '
                'soon.',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 14.5, color: AppColors.textMuted),
              ),
              if (contact.isNotEmpty) ...[
                const SizedBox(height: 18),
                Text(
                  'In an emergency call $contact.',
                  textAlign: TextAlign.center,
                  style: const TextStyle(fontWeight: FontWeight.w600),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

/// A thin strip over the app for a state the person should know about.
class StatusStrip extends StatelessWidget {
  const StatusStrip(
    this.text, {
    super.key,
    this.color = const Color(0xFF3F3F46),
  });

  final String text;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Material(
      color: color,
      child: SafeArea(
        bottom: false,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
          child: Text(
            text,
            textAlign: TextAlign.center,
            style: const TextStyle(color: Colors.white, fontSize: 12.5),
          ),
        ),
      ),
    );
  }
}

/// Asks for the new terms or privacy version once. The wording of the
/// documents is the operator's to supply; this only records who agreed to which
/// version.
class ConsentScreen extends ConsumerStatefulWidget {
  const ConsentScreen({super.key, required this.missing});

  final List<(String, String)> missing;

  @override
  ConsumerState<ConsentScreen> createState() => _ConsentScreenState();
}

class _ConsentScreenState extends ConsumerState<ConsentScreen> {
  bool _saving = false;
  String? _error;

  Future<void> _accept() async {
    setState(() {
      _saving = true;
      _error = null;
    });
    try {
      for (final (document, version) in widget.missing) {
        await ref.read(backendProvider)!.post('/safety/consents', {
          'document': document,
          'version': version,
        });
      }
      ref.invalidate(missingConsentsProvider);
    } on AppException catch (e) {
      if (mounted) setState(() => _error = e.message);
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final names = [
      for (final (d, v) in widget.missing)
        '${d == 'terms' ? 'Terms of use' : 'Privacy policy'} ($v)',
    ];
    return Scaffold(
      body: Center(
        child: Padding(
          padding: const EdgeInsets.all(32),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Text(
                'Please review our updated terms',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 20, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 10),
              Text(
                names.join('\n'),
                textAlign: TextAlign.center,
                style: const TextStyle(
                  fontSize: 14.5,
                  color: AppColors.textMuted,
                ),
              ),
              if (_error != null) ...[
                const SizedBox(height: 10),
                Text(_error!, style: const TextStyle(color: Color(0xFFD64560))),
              ],
              const SizedBox(height: 22),
              FilledButton(
                onPressed: _saving ? null : _accept,
                child: const Text('I agree'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
