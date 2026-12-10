import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../network/backend.dart';
import 'app_config.dart';

/// The public settings from `GET /app/config`. They only change what the app
/// shows; the server checks every rule again on its own.
class RemoteConfig {
  const RemoteConfig({
    this.minVersion = '',
    this.updateMandatory = false,
    this.emergencyContact = '',
    this.newBookingsEnabled = true,
    this.tipMin = 10,
    this.tipMax = 500,
    this.maintenance = false,
    this.featureFlags = '',
    this.termsVersion = '',
    this.privacyVersion = '',
    this.safetyCheckInMinutes,
  });

  factory RemoteConfig.fromJson(Map<String, dynamic> json) {
    final tips = json['tips'] as Map<String, dynamic>?;
    const shipped = RemoteConfig();
    return RemoteConfig(
      minVersion: json['minCustomerVersion'] as String? ?? '',
      updateMandatory: json['updateMandatory'] == true,
      emergencyContact: json['emergencyContact'] as String? ?? '',
      newBookingsEnabled: json['newBookingsEnabled'] != false,
      tipMin: (tips?['min'] as num?)?.round() ?? shipped.tipMin,
      tipMax: (tips?['max'] as num?)?.round() ?? shipped.tipMax,
      maintenance: json['maintenance'] == true,
      featureFlags: json['featureFlags'] as String? ?? '',
      termsVersion: json['termsVersion'] as String? ?? '',
      privacyVersion: json['privacyVersion'] as String? ?? '',
      safetyCheckInMinutes: (json['safetyCheckInMinutes'] as num?)?.round(),
    );
  }

  final String minVersion;
  final bool updateMandatory;
  final String emergencyContact;
  final bool newBookingsEnabled;
  final int tipMin;
  final int tipMax;

  /// New work is paused. Visits already under way carry on.
  final bool maintenance;

  /// `name=on,name=off` pairs the Admin Dashboard sets.
  final String featureFlags;
  final String termsVersion;
  final String privacyVersion;

  /// Asked only while a visit is under way, and only when the server says so.
  final int? safetyCheckInMinutes;

  /// Whether the named optional feature is on. [fallback] is used when the
  /// server has said nothing about it.
  bool flag(String name, {bool fallback = true}) {
    for (final part in featureFlags.split(',')) {
      final pair = part.trim().split('=');
      if (pair.length == 2 && pair[0].trim() == name) {
        return pair[1].trim().toLowerCase() == 'on';
      }
    }
    return fallback;
  }

  bool get mustUpdate =>
      updateMandatory && isOlder(AppConfig.version, minVersion);

  /// Compares dotted version numbers. An empty or odd minimum asks nothing.
  static bool isOlder(String version, String minimum) {
    if (minimum.isEmpty) return false;
    final have = version.split('.').map(int.tryParse).toList();
    final need = minimum.split('.').map(int.tryParse).toList();
    for (var i = 0; i < need.length; i++) {
      final a = i < have.length ? have[i] ?? 0 : 0;
      final b = need[i];
      if (b == null) return false;
      if (a != b) return a < b;
    }
    return false;
  }
}

/// Loaded at start and again whenever the app comes back to the front. A
/// failure leaves the shipped values; the next return tries again.
final remoteConfigProvider = FutureProvider<RemoteConfig>((ref) async {
  final backend = ref.watch(backendProvider);
  if (backend == null) return const RemoteConfig();
  final json = await backend.get('/app/config') as Map<String, dynamic>;
  return RemoteConfig.fromJson(json);
}, retry: (_, _) => null);
