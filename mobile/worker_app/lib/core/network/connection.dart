import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'backend.dart';

/// Whether the server could be reached the last time the app asked. True
/// without a server, so demos and tests never show a warning.
class ConnectionNotifier extends Notifier<bool> {
  @override
  bool build() {
    ref.watch(backendProvider)?.onConnection = (online) {
      if (ref.mounted && state != online) state = online;
    };
    return true;
  }
}

final connectionProvider = NotifierProvider<ConnectionNotifier, bool>(
  ConnectionNotifier.new,
);
