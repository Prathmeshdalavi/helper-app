import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../app/router/routes.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/motion.dart';
import '../data/session.dart';
import 'brand.dart';

class SplashScreen extends ConsumerStatefulWidget {
  const SplashScreen({super.key});

  @override
  ConsumerState<SplashScreen> createState() => _SplashScreenState();
}

class _SplashScreenState extends ConsumerState<SplashScreen> {
  Timer? _timer;

  @override
  void initState() {
    super.initState();
    // A stored session goes straight in once the splash has been seen.
    final restored = ref.read(backendProvider) == null
        ? Future.value(false)
        : ref.read(sessionProvider.notifier).restore();
    _timer = Timer(const Duration(milliseconds: 1400), () async {
      final signedIn = await restored;
      if (!mounted) return;
      if (!signedIn) {
        context.go(Routes.login);
      } else if (ref.read(sessionProvider).profileComplete) {
        context.go(Routes.home);
      } else {
        context.go(Routes.language, extra: true);
      }
    });
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return const Scaffold(
      backgroundColor: AppColors.softLavender,
      body: Center(
        child: Reveal(
          index: 3,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              BrandWordmark(size: 46),
              SizedBox(height: 10),
              Text(
                'Your work, your way',
                style: TextStyle(fontSize: 15, color: AppColors.textMuted),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
