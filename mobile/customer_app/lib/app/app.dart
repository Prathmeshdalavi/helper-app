import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../core/config/remote_config.dart';
import '../core/errors/app_exception.dart';
import '../core/network/backend.dart';
import '../core/network/connection.dart';
import '../features/auth/data/session.dart';
import '../features/booking/data/booking_store.dart';
import 'app_theme.dart';
import 'gates.dart';
import 'router/app_router.dart';
import 'router/routes.dart';

final _messengerKey = GlobalKey<ScaffoldMessengerState>();

class CustomerApp extends ConsumerWidget {
  const CustomerApp({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final router = ref.watch(routerProvider);
    // Signed out, here or because the session expired: back to sign in.
    ref.listen(sessionProvider.select((s) => s.signedIn), (before, now) {
      if (ref.read(backendProvider) != null && before == true && !now) {
        router.go(Routes.login);
      }
    });
    ref.listen(loadErrorProvider, (_, error) {
      if (error == null) return;
      // The strip over the app already says so.
      if (error.code == 'NETWORK_ERROR' && !ref.read(connectionProvider)) {
        return;
      }
      _messengerKey.currentState
        ?..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(error.message)));
    });
    return MaterialApp.router(
      title: 'HerCare',
      debugShowCheckedModeBanner: false,
      theme: AppTheme.light(),
      scaffoldMessengerKey: _messengerKey,
      routerConfig: router,
      builder: (context, child) => _Fresh(child: child!),
    );
  }
}

/// Keeps the app current and honest about its state: reloads settings and
/// visits when it returns to the front or the connection comes back, warns when
/// offline, and stops the app when an update, maintenance or new terms need it.
class _Fresh extends ConsumerStatefulWidget {
  const _Fresh({required this.child});

  final Widget child;

  @override
  ConsumerState<_Fresh> createState() => _FreshState();
}

class _FreshState extends ConsumerState<_Fresh> {
  late final AppLifecycleListener _lifecycle;
  Timer? _retry;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: _refresh);
  }

  void _refresh() {
    if (ref.read(backendProvider) == null) return;
    ref.invalidate(remoteConfigProvider);
    ref.invalidate(missingConsentsProvider);
    if (ref.read(sessionProvider).signedIn) {
      ref.read(bookingStoreProvider.notifier).refresh();
    } else {
      ref.read(sessionProvider.notifier).restore();
    }
  }

  /// While offline, asks again every few seconds; coming back reloads
  /// everything that may have changed.
  void _connection(bool online) {
    _retry?.cancel();
    if (online) {
      _refresh();
      return;
    }
    _retry = Timer.periodic(const Duration(seconds: 5), (_) async {
      try {
        await ref.read(backendProvider)?.get('/app/config');
      } on AppException {
        // Still offline; the next tick tries again.
      }
    });
  }

  @override
  void dispose() {
    _retry?.cancel();
    _lifecycle.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    ref.listen(connectionProvider, (_, online) => _connection(online));
    final online = ref.watch(connectionProvider);
    final config = ref.watch(remoteConfigProvider).value;
    if (config?.mustUpdate == true) {
      return const Scaffold(
        body: Center(
          child: Padding(
            padding: EdgeInsets.all(32),
            child: Text(
              'Please update HerCare to continue.',
              textAlign: TextAlign.center,
              style: TextStyle(fontSize: 18, fontWeight: FontWeight.w600),
            ),
          ),
        ),
      );
    }
    final visitUnderWay = ref
        .watch(bookingStoreProvider)
        .any((b) => b.isActive);
    if (config?.maintenance == true && !visitUnderWay) {
      return MaintenanceScreen(contact: config!.emergencyContact);
    }
    final missing = ref.watch(missingConsentsProvider).value ?? const [];
    if (missing.isNotEmpty) return ConsentScreen(missing: missing);
    final notice = !online
        ? "You're offline. Reconnecting…"
        : config?.maintenance == true
        ? 'Maintenance: new bookings are paused. Your visit carries on.'
        : null;
    return Stack(
      children: [
        widget.child,
        if (notice != null)
          Positioned(top: 0, left: 0, right: 0, child: StatusStrip(notice)),
      ],
    );
  }
}
