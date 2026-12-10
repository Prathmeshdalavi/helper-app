import '../../../core/config/app_config.dart';
import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import 'booking_store.dart';

/// The `payment` object the server expects for a chosen method.
Map<String, dynamic> paymentBody(PaymentMethod method) {
  if (method.id == 'wallet') return {'method': 'WALLET'};
  if (method.id.startsWith(PaymentMethod.upiIdPrefix)) {
    return {
      'method': 'UPI',
      'upiId': method.id.substring(PaymentMethod.upiIdPrefix.length),
    };
  }
  return {'method': 'UPI', 'upiApp': method.id};
}

/// Waits for a payment to finish. False when it failed; throws when the bank
/// has still not answered after about half a minute.
Future<bool> settlePayment(
  Backend backend,
  Map<String, dynamic> payment, {
  Duration every = const Duration(seconds: 2),
}) async {
  var current = payment;
  final id = current['id'] as String;
  // The development server has no real gateway: complete its sandbox payment.
  if (!AppConfig.isProd &&
      current['status'] == 'PENDING' &&
      current['provider'] == 'sandbox') {
    current = await backend.post('/payments/$id/sandbox-complete', {
      'success': true,
    }) as Map<String, dynamic>;
  }
  for (var i = 0; i < 15 && current['status'] == 'PENDING'; i++) {
    await Future<void>.delayed(every);
    current = await backend.get('/payments/$id') as Map<String, dynamic>;
  }
  if (current['status'] == 'PENDING') {
    throw const AppException(
      'PAYMENT_PENDING',
      'Your bank has not confirmed this payment yet.',
    );
  }
  return current['status'] == 'SUCCEEDED';
}
