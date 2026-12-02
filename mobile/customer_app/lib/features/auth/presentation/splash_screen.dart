import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../app/router/routes.dart';
import '../data/session.dart';
import 'widgets/brand_wordmark.dart';

/// Solid brand-colour splash, then on to login.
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
    final restored = ref.read(sessionProvider.notifier).restore();
    _timer = Timer(const Duration(milliseconds: 1800), () async {
      final signedIn = await restored;
      if (mounted) context.go(signedIn ? Routes.home : Routes.login);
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
      backgroundColor: AppColors.lavender,
      body: Center(child: BrandWordmark(size: 46, color: Colors.white)),
    );
  }
}
