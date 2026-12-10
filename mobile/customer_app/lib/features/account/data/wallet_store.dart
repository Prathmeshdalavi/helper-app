import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';
import '../../booking/data/payments.dart';

/// One line in the wallet history.
class WalletEntry {
  const WalletEntry({
    required this.title,
    required this.amount,
    required this.at,
    this.detail,
  });

  final String title;

  /// Positive when money came in, negative when it went out.
  final double amount;
  final DateTime at;
  final String? detail;
}

class WalletState {
  const WalletState({this.cash = 0, this.bonus = 0, this.entries = const []});

  final double cash;
  final double bonus;

  /// Newest first.
  final List<WalletEntry> entries;

  double get balance => cash + bonus;

  factory WalletState.fromJson(Map<String, dynamic> json) => WalletState(
    cash: (json['cash'] as num).toDouble(),
    bonus: (json['bonus'] as num).toDouble(),
    entries: [
      for (final e in (json['entries'] as List).cast<Map<String, dynamic>>())
        WalletEntry(
          title: e['title'] as String,
          detail: e['detail'] as String?,
          amount: (e['amount'] as num).toDouble(),
          at: DateTime.parse(e['at'] as String).toLocal(),
        ),
    ],
  );
}

/// The customer's wallet. With a server, the balance is only ever the one the
/// server reports.
class WalletNotifier extends Notifier<WalletState> {
  /// Adding at least this much earns a bonus. Without a server these are the
  /// demo's figures; with one, nothing is promised until the server has said.
  static int bonusThreshold = 500;
  static int bonusPercent = 5;

  /// The bonus that comes with adding [amount] rupees.
  static int bonusFor(int amount) =>
      bonusPercent > 0 && amount >= bonusThreshold
      ? amount * bonusPercent ~/ 100
      : 0;

  @override
  WalletState build() {
    final served = ref.watch(backendProvider) != null;
    bonusThreshold = 500;
    bonusPercent = served ? 0 : 5;
    if (served && ref.watch(sessionProvider.select((s) => s.phone)) != null) {
      Future.microtask(refresh);
    }
    return const WalletState();
  }

  Future<void> refresh() async {
    final backend = ref.read(backendProvider);
    if (backend == null) return;
    try {
      final json = await backend.get('/wallet');
      final wallet = json! as Map<String, dynamic>;
      bonusThreshold = (wallet['bonusThreshold'] as num?)?.round() ?? 0;
      bonusPercent = (wallet['bonusPercent'] as num?)?.round() ?? 0;
      state = WalletState.fromJson(wallet);
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  /// Buys [amount] rupees of wallet money. False when the payment failed.
  Future<bool> addMoney(
    Backend backend,
    int amount,
    Map<String, dynamic> payment,
  ) async {
    final started = await backend.post('/wallet/topups', {
      'amount': amount,
      'payment': payment,
    }, Backend.newKey());
    final paid = await settlePayment(backend, started! as Map<String, dynamic>);
    await refresh();
    return paid;
  }

  /// Demo only.
  void topUp(int amount) {
    final bonus = bonusFor(amount);
    final now = DateTime.now();
    state = WalletState(
      cash: state.cash + amount,
      bonus: state.bonus + bonus,
      entries: [
        if (bonus > 0)
          WalletEntry(
            title: 'Bonus on top-up',
            amount: bonus.toDouble(),
            at: now,
            detail: '5% extra',
          ),
        WalletEntry(
          title: 'Added to wallet',
          amount: amount.toDouble(),
          at: now,
        ),
        ...state.entries,
      ],
    );
  }

  /// Pays [amount] from the wallet, cash first. Returns false if too low.
  /// Demo only.
  bool spend(double amount, String title) {
    if (state.balance + 0.001 < amount) return false;
    final fromCash = amount <= state.cash ? amount : state.cash;
    final fromBonus = amount - fromCash;
    state = WalletState(
      cash: state.cash - fromCash,
      bonus: state.bonus - fromBonus,
      entries: [
        WalletEntry(title: title, amount: -amount, at: DateTime.now()),
        ...state.entries,
      ],
    );
    return true;
  }

  /// Demo only.
  void refund(double amount, String title) {
    state = WalletState(
      cash: state.cash + amount,
      bonus: state.bonus,
      entries: [
        WalletEntry(
          title: title,
          amount: amount,
          at: DateTime.now(),
          detail: 'Instant refund',
        ),
        ...state.entries,
      ],
    );
  }
}

final walletProvider = NotifierProvider<WalletNotifier, WalletState>(
  WalletNotifier.new,
);
