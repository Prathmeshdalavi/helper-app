import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:image_picker/image_picker.dart';

/// A picture taken for upload.
typedef Photo = ({Uint8List bytes, String name});

/// Opens the camera. Null when the person backs out.
typedef PhotoPicker = Future<Photo?> Function();

final photoPickerProvider = Provider<PhotoPicker>(
  (ref) => () async {
    // Kept under the server's 5 MB limit.
    final file = await ImagePicker().pickImage(
      source: ImageSource.camera,
      maxWidth: 1600,
      imageQuality: 80,
    );
    if (file == null) return null;
    return (bytes: await file.readAsBytes(), name: file.name);
  },
);

/// The multipart body the upload endpoints expect.
FormData photoForm(Photo photo) => FormData.fromMap({
  'file': MultipartFile.fromBytes(photo.bytes, filename: photo.name),
});
