import 'package:material_ui/material_ui.dart';

import '../../core/errors/app_exception.dart';
import 'premium.dart';

/// Runs a server action and tells the user when it fails. True on success.
Future<bool> guard(BuildContext context, Future<void> Function() action) async {
  try {
    await action();
    return true;
  } on AppException catch (e) {
    if (context.mounted) toast(context, e.message);
    return false;
  }
}
