import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:geolocator/geolocator.dart';

import '../errors/app_exception.dart';

typedef GeoPoint = ({double latitude, double longitude});

/// A reading wider than this (Android's "approximate" permission, or a poor
/// fix) could put the address in the wrong area, so it is not used.
const _worstAccuracyMetres = 500;

/// On Android the phone's own location service is used. Google's would first
/// ask the customer to accept its "Location Accuracy" terms, and gives nothing
/// to one who says no.
LocationSettings _settings() {
  const accuracy = LocationAccuracy.high;
  const limit = Duration(seconds: 20);
  return defaultTargetPlatform == TargetPlatform.android
      ? AndroidSettings(
          accuracy: accuracy,
          timeLimit: limit,
          forceLocationManager: true,
        )
      : const LocationSettings(accuracy: accuracy, timeLimit: limit);
}

/// Where the phone is now. Asks for permission when needed; every way of
/// failing is an [AppException] with words the customer can act on.
Future<GeoPoint> _deviceLocation() async {
  const code = 'LOCATION_UNAVAILABLE';
  try {
    if (!await Geolocator.isLocationServiceEnabled()) {
      throw const AppException(code, 'Turn on location and try again.');
    }
    var permission = await Geolocator.checkPermission();
    if (permission == LocationPermission.denied) {
      permission = await Geolocator.requestPermission();
    }
    if (permission == LocationPermission.deniedForever) {
      throw const AppException(
        code,
        "Location is blocked. Allow it in your phone's settings.",
      );
    }
    if (permission == LocationPermission.denied) {
      throw const AppException(code, 'Location permission was not given.');
    }
    final at = await Geolocator.getCurrentPosition(
      locationSettings: _settings(),
    );
    if (at.accuracy > _worstAccuracyMetres) {
      throw const AppException(
        code,
        'Your location is not exact enough. Allow precise location.',
      );
    }
    return (latitude: at.latitude, longitude: at.longitude);
  } on AppException {
    rethrow;
  } catch (_) {
    throw const AppException(code, 'Could not get your location. Try again.');
  }
}

/// Replaced in tests, which have no phone to ask.
final currentLocationProvider = Provider<Future<GeoPoint> Function()>(
  (ref) => _deviceLocation,
);
