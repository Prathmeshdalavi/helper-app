import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/ui.dart';

/// Emergency options. With a server, choosing one records an alert for the
/// safety desk. TODO(safety): dial the numbers and share live location.
Future<void> showSosSheet(BuildContext context) => showAppSheet<void>(
  context,
  builder: (sheet) {
    final backend = ProviderScope.containerOf(context).read(backendProvider);

    Future<void> act(String demo, String then) async {
      Navigator.pop(sheet);
      if (backend == null) {
        toast(context, demo);
        return;
      }
      var message = 'Alert recorded for the safety desk. $then';
      try {
        await backend.post('/experts/me/sos', <String, dynamic>{});
      } on AppException {
        message = 'Alert not sent. Call 112 now.';
      }
      if (context.mounted) toast(context, message);
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const Text(
          'Are you safe?',
          style: TextStyle(fontSize: 21, fontWeight: FontWeight.w700),
        ),
        const SizedBox(height: 4),
        Text(
          backend == null ? 'Demo only: nothing is sent or dialled yet.' : 'Choosing an option records an alert for the HerCare safety desk. The app does not dial or message anyone yet, so call 112 yourself if you are in danger.',
          style: const TextStyle(color: AppColors.textMuted),
        ),
        const SizedBox(height: 10),
        AppRow(
          icon: Icons.local_police_rounded,
          title: 'Call police (112)',
          color: AppColors.danger,
          fill: AppColors.dangerSoft,
          onTap: () => act('Would call 112 (demo)', 'Dial 112 now.'),
        ),
        AppRow(
          icon: Icons.support_agent_rounded,
          title: 'Call HerCare safety desk',
          color: AppColors.danger,
          fill: AppColors.dangerSoft,
          onTap: () => act(
            'Would call the safety desk (demo)',
            'Keep your phone with you.',
          ),
        ),
        AppRow(
          icon: Icons.share_location_rounded,
          title: 'Share my live location',
          color: AppColors.danger,
          fill: AppColors.dangerSoft,
          onTap: () => act(
            'Would share your location (demo)',
            'Live location is not shared yet.',
          ),
        ),
      ],
    );
  },
);
