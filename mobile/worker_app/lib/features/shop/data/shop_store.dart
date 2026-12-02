import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';

import '../../earnings/data/earnings_store.dart';
import '../domain/shop_item.dart';

/// The demo catalogue. Its ids also pick the pictures for the server's items.
const shopItems = <ShopItem>[
  ShopItem(
    id: 'apron',
    section: ShopSection.uniform,
    name: 'Work apron',
    about: 'Two deep pockets, washes easily.',
    price: 140,
    art: ProductArt.apron,
  ),
  ShopItem(
    id: 'tunic',
    section: ShopSection.uniform,
    name: 'Uniform tunic',
    about: 'Soft cotton in HerCare lavender.',
    price: 320,
    art: ProductArt.tunic,
    soldOut: true,
  ),
  ShopItem(
    id: 'cycle',
    section: ShopSection.accessories,
    name: 'Ladies cycle',
    about: 'Step-through frame with basket and carrier.',
    price: 4800,
    art: ProductArt.cycle,
    soldOut: true,
  ),
  ShopItem(
    id: 'cycle-dp',
    section: ShopSection.accessories,
    name: 'Cycle down payment',
    about: 'Pay part now and the rest from later payouts.',
    price: 1600,
    art: ProductArt.cyclePlan,
  ),
  ShopItem(
    id: 'kit',
    section: ShopSection.accessories,
    name: 'Care kit',
    about: 'Gloves, masks and hand cream.',
    price: 70,
    art: ProductArt.careKit,
  ),
  ShopItem(
    id: 'bag',
    section: ShopSection.accessories,
    name: 'Tote bag',
    about: 'Room for your uniform and lunch.',
    price: 180,
    art: ProductArt.bag,
  ),
  ShopItem(
    id: 'bottle',
    section: ShopSection.accessories,
    name: 'Steel bottle',
    about: 'Keeps water cool through a shift.',
    price: 150,
    art: ProductArt.bottle,
  ),
  ShopItem(
    id: 'umbrella',
    section: ShopSection.accessories,
    name: 'Folding umbrella',
    about: 'Small enough for your bag.',
    price: 220,
    art: ProductArt.umbrella,
  ),
];

class ShopCatalogNotifier extends Notifier<List<ShopItem>> {
  @override
  List<ShopItem> build() =>
      ref.watch(backendProvider) == null ? shopItems : const [];

  void set(List<ShopItem> items) => state = items;
}

/// What can be ordered.
final shopCatalogProvider =
    NotifierProvider<ShopCatalogNotifier, List<ShopItem>>(
      ShopCatalogNotifier.new,
    );

/// Ids of the items already ordered.
class OrdersNotifier extends Notifier<Set<String>> {
  @override
  Set<String> build() {
    if (watchSignedIn(ref)) Future.microtask(refresh);
    return const {};
  }

  void _apply(Object? data) {
    final list = (data! as List).cast<Map<String, dynamic>>();
    ref.read(shopCatalogProvider.notifier).set([
      for (final i in list)
        ShopItem(
          id: i['id'] as String,
          section: i['section'] == ShopSection.uniform.name
              ? ShopSection.uniform
              : ShopSection.accessories,
          name: i['name'] as String,
          about: i['about'] as String,
          price: (i['price'] as num).round(),
          art:
              shopItems.where((s) => s.id == i['id']).firstOrNull?.art ??
              ProductArt.bag,
          soldOut: i['soldOut'] == true,
        ),
    ]);
    state = {
      for (final i in list)
        if (i['ordered'] == true) i['id'] as String,
    };
  }

  Future<void> refresh() async {
    final backend = ref.read(backendProvider);
    if (backend == null) return;
    try {
      _apply(await backend.get('/experts/me/shop'));
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  /// Orders on the server, which checks stock and the waiting pay.
  Future<void> place(ShopItem item) async {
    final earnings = ref.read(earningsProvider.notifier);
    _apply(
      await ref.read(backendProvider)!.post('/experts/me/shop/orders', {
        'itemId': item.id,
      }),
    );
    await earnings.refresh();
  }

  /// Demo only: orders [item] and books its cost against the next payout. Refused when it
  /// is sold out, already ordered, or costs more than is waiting to be paid.
  bool order(ShopItem item) {
    final earnings = ref.read(earningsProvider);
    if (item.soldOut ||
        state.contains(item.id) ||
        item.price > earnings.month.remaining(earnings.hasPan)) {
      return false;
    }
    ref.read(earningsProvider.notifier).addProductCost(item.price);
    state = {...state, item.id};
    return true;
  }
}

final ordersProvider = NotifierProvider<OrdersNotifier, Set<String>>(
  OrdersNotifier.new,
);
