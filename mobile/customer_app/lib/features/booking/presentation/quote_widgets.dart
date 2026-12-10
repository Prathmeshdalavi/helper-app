import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/app_theme.dart';
import '../../../shared/widgets/premium.dart';
import '../data/booking_store.dart';

/// Typing a coupon on checkout. The server decides whether it applies and what
/// it is worth.
class CouponCard extends ConsumerStatefulWidget {
  const CouponCard({super.key, required this.applied});

  /// The code the server applied to the current price, if any.
  final String? applied;

  @override
  ConsumerState<CouponCard> createState() => _CouponCardState();
}

class _CouponCardState extends ConsumerState<CouponCard> {
  late final _code = TextEditingController(text: ref.read(couponProvider));

  @override
  void dispose() {
    _code.dispose();
    super.dispose();
  }

  void _apply() {
    FocusScope.of(context).unfocus();
    ref.read(couponProvider.notifier).set(_code.text);
  }

  @override
  Widget build(BuildContext context) {
    final typed = ref.watch(couponProvider);
    final applied = widget.applied;
    return AppCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: TextField(
                  controller: _code,
                  textCapitalization: TextCapitalization.characters,
                  maxLength: 20,
                  decoration: const InputDecoration(
                    labelText: 'Coupon code',
                    counterText: '',
                  ),
                  onSubmitted: (_) => _apply(),
                ),
              ),
              const SizedBox(width: 10),
              TextButton(
                onPressed: typed.isEmpty
                    ? _apply
                    : () {
                        _code.clear();
                        ref.read(couponProvider.notifier).set('');
                      },
                child: Text(typed.isEmpty ? 'Apply' : 'Remove'),
              ),
            ],
          ),
          if (applied != null)
            Padding(
              padding: const EdgeInsets.only(top: 6),
              child: Text(
                '$applied applied',
                style: const TextStyle(
                  fontSize: 12.5,
                  fontWeight: FontWeight.w600,
                  color: AppColors.lavender,
                ),
              ),
            ),
        ],
      ),
    );
  }
}
