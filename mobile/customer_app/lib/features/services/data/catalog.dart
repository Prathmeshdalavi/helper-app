import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:material_ui/material_ui.dart';

import '../../../core/network/backend.dart';
import '../../account/data/demo_faq.dart';
import '../../auth/data/session.dart';
import '../../booking/data/demo_inclusions.dart';
import '../domain/service_detail.dart';
import '../domain/service_item.dart';
import 'demo_extra_services.dart';
import 'demo_service_details.dart';
import 'demo_services.dart';

class Offer {
  const Offer(
    this.code,
    this.title,
    this.detail,
    this.icon, {
    this.badge = '',
    this.automatic = false,
  });

  final String code;

  /// Short form for a chip, such as "10% off".
  final String badge;

  /// Applied by the server without a code.
  final bool automatic;
  final String title;
  final String detail;
  final IconData icon;
}

const _bundledOffers = [
  Offer(
    'FIRST20',
    '20% off your first booking',
    'Applied automatically at checkout. Valid on any service.',
    Icons.local_offer_rounded,
    badge: '20% off',
  ),
  Offer(
    'HABIT3',
    '3 visits, one low price',
    'Book three one-hour visits together and save on each.',
    Icons.event_repeat_rounded,
  ),
  Offer(
    'WEEKDAY',
    'Cheaper on weekday mornings',
    'Visits between 7 and 11 am, Monday to Friday.',
    Icons.wb_twilight_rounded,
  ),
];

/// What can be booked and read about. Photos and icons ship with the app; names
/// and prices come from the server.
class Catalog {
  const Catalog({
    this.categories = DemoServices.categories,
    this.extras = DemoExtraServices.all,
    this.taskGroups = DemoInclusions.groups,
    this.faq = DemoFaq.categories,
    this.offers = const [],
  });

  final List<ServiceCategory> categories;
  final List<ExtraService> extras;
  final List<TaskGroup> taskGroups;
  final List<FaqCategory> faq;
  final List<Offer> offers;
}

typedef _Json = Map<String, dynamic>;

class CatalogNotifier extends Notifier<Catalog> {
  @override
  Catalog build() {
    if (ref.watch(backendProvider) != null &&
        ref.watch(sessionProvider.select((s) => s.phone)) != null) {
      Future.microtask(refresh);
    }
    // The bundled copy is shown until the server answers. Offers are different:
    // with a server none is shown unless the server has said it is valid.
    return Catalog(
      offers: ref.watch(backendProvider) == null ? _bundledOffers : const [],
    );
  }

  Future<void> refresh() async {
    final backend = ref.read(backendProvider);
    if (backend == null) return;
    try {
      final results = await Future.wait([
        backend.get('/catalog/categories'),
        backend.get('/catalog/extras'),
        backend.get('/catalog/tasks'),
        backend.get('/support/faq'),
        backend.get('/offers'),
      ]);
      List<_Json> list(int i) => (results[i] as List).cast<_Json>();
      state = Catalog(
        categories: [for (final c in list(0)) _category(c)],
        extras: [for (final e in list(1)) _extra(e)],
        taskGroups: [for (final g in list(2)) _group(g)],
        faq: [
          for (final c in list(3))
            FaqCategory(c['title'] as String, [
              for (final f in (c['items'] as List).cast<_Json>())
                Faq(
                  f['question'] as String,
                  f['answer'] as String,
                  action: f['action'] as String?,
                ),
            ]),
        ],
        offers: [
          for (final o in list(4))
            Offer(
              o['code'] as String,
              o['title'] as String,
              o['detail'] as String,
              _bundledOffers
                      .where((b) => b.code == o['code'])
                      .firstOrNull
                      ?.icon ??
                  Icons.local_offer_rounded,
              badge: o['badge'] as String? ?? '',
              automatic: o['automatic'] as bool? ?? false,
            ),
        ],
      );
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  static ServiceCategory _category(_Json json) {
    final id = json['id'] as String;
    final art =
        DemoServices.categories.where((c) => c.id == id).firstOrNull ??
        DemoServices.cleaning;
    return ServiceCategory(
      id: id,
      title: json['title'] as String,
      tagline: json['tagline'] as String? ?? '',
      price: (json['price'] as num).round(),
      originalPrice: (json['originalPrice'] as num).round(),
      rating: (json['rating'] as num?)?.toDouble() ?? 0,
      icon: art.icon,
      tint: art.tint,
      accent: art.accent,
      image: art.image,
      focus: art.focus,
    );
  }

  static ExtraService _extra(_Json json) => ExtraService(
    title: json['title'] as String,
    tagline: json['tagline'] as String? ?? '',
    price: (json['price'] as num).round(),
    icon:
        DemoExtraServices.all
            .where((e) => e.title == json['title'])
            .firstOrNull
            ?.icon ??
        Icons.home_repair_service_outlined,
  );

  static TaskGroup _group(_Json json) => TaskGroup(
    title: json['title'] as String,
    included: (json['included'] as List).cast<String>(),
    notIncluded: (json['notIncluded'] as List?)?.cast<String>() ?? const [],
    icon:
        DemoInclusions.groups
            .where((g) => g.title == json['title'])
            .firstOrNull
            ?.icon ??
        Icons.checklist_rounded,
  );
}

final catalogProvider = NotifierProvider<CatalogNotifier, Catalog>(
  CatalogNotifier.new,
);

final _serverDetailProvider = FutureProvider.autoDispose
    .family<ServiceDetail, String>((ref, id) async {
      final json =
          await ref.watch(backendProvider)!.get('/catalog/categories/$id')
              as _Json;
      return ServiceDetail(
        about: json['about'] as String? ?? '',
        duration: json['duration'] as String? ?? '',
        included: (json['included'] as List?)?.cast<String>() ?? const [],
        notIncluded: (json['notIncluded'] as List?)?.cast<String>() ?? const [],
        reviewCount: (json['reviewCount'] as num?)?.round() ?? 0,
        // Written reviews are not collected yet.
        reviews: const [],
      );
    });

/// The detail text for a service, or null when there is none.
ServiceDetail? watchServiceDetail(WidgetRef ref, String id) {
  final bundled = DemoServiceDetails.byId(id);
  if (ref.watch(backendProvider) == null) return bundled;
  final loaded = ref.watch(_serverDetailProvider(id)).value;
  if (loaded != null) return loaded;
  if (bundled == null) return null;
  // Never show the sample reviews as if customers wrote them.
  return ServiceDetail(
    about: bundled.about,
    duration: bundled.duration,
    included: bundled.included,
    notIncluded: bundled.notIncluded,
    reviews: const [],
    reviewCount: 0,
  );
}
