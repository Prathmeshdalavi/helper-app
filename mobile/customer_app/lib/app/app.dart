import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../core/network/backend.dart';
import '../features/auth/data/session.dart';
import 'app_theme.dart';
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
    );
  }
}
