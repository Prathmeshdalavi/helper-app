import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/art.dart';
import '../../../shared/widgets/ui.dart';
import '../data/hospitals_store.dart';

class HospitalsScreen extends ConsumerStatefulWidget {
  const HospitalsScreen({super.key});

  @override
  ConsumerState<HospitalsScreen> createState() => _HospitalsScreenState();
}

class _HospitalsScreenState extends ConsumerState<HospitalsScreen> {
  String _query = '';

  @override
  Widget build(BuildContext context) {
    final demo = ref.watch(backendProvider) == null;
    final shown = watchHospitals(ref, _query.trim());
    return AppPage(
      title: 'Cashless hospitals',
      children: [
        ClipRRect(
          borderRadius: BorderRadius.circular(22),
          child: SizedBox(
            height: 150,
            child: ExcludeSemantics(
              child: CustomPaint(size: Size.infinite, painter: MapPainter()),
            ),
          ),
        ),
        const SizedBox(height: 14),
        TextField(
          onChanged: (v) => setState(() => _query = v),
          decoration: const InputDecoration(
            hintText: 'Search by name or area',
            prefixIcon: Icon(Icons.search_rounded),
          ),
        ),
        const SizedBox(height: 14),
        if (shown == null)
          const Center(child: CircularProgressIndicator())
        else if (shown.isEmpty)
          const EmptyState(
            icon: Icons.search_off_rounded,
            title: 'Nothing found',
            message: 'Try another area.',
          )
        else
          MenuCard(
            children: [
              for (final (name, area, km) in shown)
                AppRow(
                  icon: Icons.local_hospital_rounded,
                  color: AppColors.danger,
                  fill: AppColors.dangerSoft,
                  title: name,
                  subtitle: km == null ? area : '$area · $km km',
                  trailing: IconButton.filledTonal(
                    tooltip: 'Directions to $name',
                    onPressed: () => toast(
                      context,
                      demo
                          ? 'Opens maps directions (demo)'
                          : 'Map directions are not built yet',
                    ),
                    icon: const Icon(Icons.directions_rounded),
                  ),
                ),
            ],
          ),
        const SizedBox(height: 12),
        if (demo)
          const Text(
            'Made-up hospitals for the demo.',
            style: TextStyle(fontSize: 12.5, color: AppColors.textMuted),
          ),
      ],
    );
  }
}
