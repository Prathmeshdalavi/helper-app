import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';

typedef _Json = Map<String, dynamic>;

class SupportMessage {
  const SupportMessage(this.text, this.mine, this.at);

  final String text;
  final bool mine;
  final DateTime at;

  static List<SupportMessage> listFrom(Object? data) => [
    for (final m in (data! as List).cast<_Json>())
      SupportMessage(
        m['body'] as String,
        m['sender'] == 'CUSTOMER',
        DateTime.parse(m['createdAt'] as String).toLocal(),
      ),
  ];
}

class Refund {
  const Refund({
    required this.bookingCode,
    required this.amount,
    required this.destination,
    required this.pending,
  });

  final String bookingCode;
  final double amount;
  final String destination;
  final bool pending;
}

/// The customer's refunds, newest first. Empty without a server.
final refundsProvider = FutureProvider.autoDispose<List<Refund>>((ref) async {
  final backend = ref.watch(backendProvider);
  if (backend == null) return const [];
  final list = await backend.get('/refunds') as List;
  return [
    for (final r in list.cast<_Json>())
      Refund(
        bookingCode: r['bookingCode'] as String? ?? '',
        amount: (r['amount'] as num).toDouble(),
        destination: r['destination'] == 'WALLET'
            ? 'your wallet'
            : 'your payment method',
        pending: r['status'] == 'PENDING',
      ),
  ];
});
