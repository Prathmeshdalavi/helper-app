import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/location/location_service.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/guard.dart';
import '../../../shared/widgets/premium.dart';

/// Whether the server serves a place. Null without a server.
final _servedProvider = FutureProvider.autoDispose.family<bool?, GeoPoint>((
  ref,
  at,
) async {
  final backend = ref.watch(backendProvider);
  if (backend == null) return null;
  final json = await backend.get(
    '/zones/check',
    query: {'latitude': at.latitude, 'longitude': at.longitude},
  ) as Map<String, dynamic>;
  return json['serviceable'] as bool?;
}, retry: (_, _) => null);

/// The part of the address form that adds the phone's location.
class AddressLocation extends StatelessWidget {
  const AddressLocation({
    super.key,
    required this.pin,
    required this.locating,
    required this.error,
    required this.dropped,
    required this.onUse,
    required this.onRemove,
  });

  final GeoPoint? pin;
  final bool locating;
  final String? error;

  /// The saved location no longer fits the typed area.
  final bool dropped;
  final VoidCallback onUse;
  final VoidCallback onRemove;

  static const _note = TextStyle(
    fontSize: 12.5,
    height: 1.4,
    color: AppInk.muted,
  );

  @override
  Widget build(BuildContext context) {
    final at = pin;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(
              at == null
                  ? Icons.my_location_rounded
                  : Icons.check_circle_rounded,
              size: 18,
              color: at == null ? AppColors.lavender : premiumGreen,
            ),
            const SizedBox(width: 4),
            if (at == null)
              TextButton(
                onPressed: locating ? null : onUse,
                child: Text(
                  locating ? 'Finding you…' : 'Use my current location',
                ),
              )
            else ...[
              const Expanded(child: Text('Location added')),
              TextButton(onPressed: onRemove, child: const Text('Remove')),
            ],
          ],
        ),
        if (error != null)
          Text(error!, style: _note.copyWith(color: const Color(0xFFB3261E)))
        else if (at != null)
          _Served(at: at)
        else
          Text(
            dropped
                ? 'The area changed. Add the location again from that place.'
                : 'Use it only when you are at this address. It decides '
                      'whether we can come and the local price.',
            style: _note,
          ),
      ],
    );
  }
}

class _Served extends ConsumerStatefulWidget {
  const _Served({required this.at});

  final GeoPoint at;

  @override
  ConsumerState<_Served> createState() => _ServedState();
}

class _ServedState extends ConsumerState<_Served> {
  GeoPoint? _waiting;

  Future<void> _join() async {
    final at = widget.at;
    final ok = await guard(
      context,
      () => ref.read(backendProvider)!.post('/zones/waitlist', {
        'latitude': at.latitude,
        'longitude': at.longitude,
      }),
    );
    if (ok && mounted) setState(() => _waiting = at);
  }

  @override
  Widget build(BuildContext context) {
    // A failed check says nothing; the server checks again when booking.
    final served = ref.watch(_servedProvider(widget.at)).value;
    if (served == null) return const SizedBox.shrink();
    if (served) {
      return const Text(
        'We serve this location.',
        style: AddressLocation._note,
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Text(
          'We do not serve this location yet.',
          style: AddressLocation._note,
        ),
        if (_waiting == widget.at)
          const Text(
            'You are on the waiting list.',
            style: AddressLocation._note,
          )
        else
          TextButton(
            onPressed: _join,
            child: const Text('Join the waiting list'),
          ),
      ],
    );
  }
}
