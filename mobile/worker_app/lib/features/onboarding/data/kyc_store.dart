import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/media/photo_picker.dart';
import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';
import '../domain/kyc.dart';

typedef _Json = Map<String, dynamic>;

/// Document statuses for the signed-in expert.
class KycNotifier extends Notifier<Map<KycDoc, DocStatus>> {
  @override
  Map<KycDoc, DocStatus> build() {
    if (watchSignedIn(ref)) Future.microtask(refresh);
    return {for (final d in KycDoc.values) d: DocStatus.missing};
  }

  Future<void> refresh() async {
    final backend = ref.read(backendProvider);
    if (backend == null) return;
    try {
      final me = await backend.get('/experts/me') as _Json;
      _apply(me['documents']);
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  void _apply(Object? documents) {
    final map = documents! as _Json;
    state = {
      for (final d in KycDoc.values)
        d: switch (map[d.name]) {
          'verified' => DocStatus.verified,
          'inReview' => DocStatus.inReview,
          _ => DocStatus.missing,
        },
    };
  }

  /// Demo only: pretends the document was sent.
  void upload(KycDoc doc) => state = {...state, doc: DocStatus.inReview};

  /// Sends a photo of [doc] for review.
  Future<void> send(KycDoc doc, Photo photo) async {
    _apply(
      await ref
          .read(backendProvider)!
          .post('/experts/me/documents/${doc.name}', photoForm(photo)),
    );
  }

  /// The demo account has finished everything except PAN.
  void seedVerified() => state = {
    for (final d in KycDoc.values)
      d: d == KycDoc.pan ? DocStatus.missing : DocStatus.verified,
  };

  void reset() => state = {for (final d in KycDoc.values) d: DocStatus.missing};
}

final kycProvider = NotifierProvider<KycNotifier, Map<KycDoc, DocStatus>>(
  KycNotifier.new,
);
