/// Where a booking is in its life.
enum BookingStatus {
  /// Paid; an expert is assigned shortly before the start time.
  confirmed,

  /// The expert is at the door.
  arrived,

  /// The visit has started.
  inProgress,

  /// The last couple of minutes of the visit.
  aboutToEnd,

  completed,
  cancelled,
}

/// Rupee breakdown for one booking.
///
/// With a server every figure comes from the server's quote or booking and
/// nothing is worked out here. The plain constructor makes up a bill for the
/// bundled demo data only.
class Bill {
  const Bill({required this.service, required this.original})
    : _platformFee = null,
      _tax = null,
      _total = null,
      travel = 0;

  const Bill.fromServer({
    required this.service,
    required this.original,
    required this._platformFee,
    required this._tax,
    required this._total,
    this.travel = 0,
  });

  factory Bill.fromJson(Map<String, dynamic> json) {
    double money(String key) => (json[key] as num?)?.toDouble() ?? 0;
    return Bill.fromServer(
      service: money('service'),
      original: money('original'),
      platformFee: money('platformFee'),
      tax: money('tax'),
      total: money('total'),
      travel: money('travel'),
    );
  }

  final num service;
  final num original;
  final double travel;
  final double? _platformFee;
  final double? _tax;
  final double? _total;

  double get platformFee => _platformFee ?? 10;
  double get tax => _tax ?? _round(service * 0.05 + platformFee * 0.18);
  double get total => _total ?? _round(service + platformFee + tax);
  num get savings => original - service;

  static double _round(double v) => (v * 100).roundToDouble() / 100;
}

/// The cancellation and reschedule rules of one quote or booking. The defaults
/// describe the demo data; with a server they are always replaced.
class BookingRules {
  const BookingRules({
    this.freeCancellationMinutes = 120,
    this.cancellationFee = 49,
    this.arrivedFeePercent = 100,
    this.rescheduleLimit = 1,
    this.reschedulesUsed = 0,
    this.maxExtraMinutes = 240,
  });

  factory BookingRules.fromJson(Map<String, dynamic>? json) {
    const demo = BookingRules();
    if (json == null) return demo;
    int whole(String key, int other) => (json[key] as num?)?.round() ?? other;
    return BookingRules(
      freeCancellationMinutes: whole(
        'freeCancellationMinutes',
        demo.freeCancellationMinutes,
      ),
      cancellationFee:
          (json['cancellationFee'] as num?)?.toDouble() ?? demo.cancellationFee,
      arrivedFeePercent: whole('arrivedFeePercent', demo.arrivedFeePercent),
      rescheduleLimit: whole('rescheduleLimit', demo.rescheduleLimit),
      reschedulesUsed: whole('reschedulesUsed', 0),
      maxExtraMinutes: whole('maxExtraMinutes', demo.maxExtraMinutes),
    );
  }

  final int freeCancellationMinutes;
  final double cancellationFee;
  final int arrivedFeePercent;
  final int rescheduleLimit;
  final int reschedulesUsed;
  final int maxExtraMinutes;

  /// "2 hours" or "90 minutes".
  String get cutoffLabel => freeCancellationMinutes % 60 == 0
      ? '${freeCancellationMinutes ~/ 60} hours'
      : '$freeCancellationMinutes minutes';

  String get arrivedText => arrivedFeePercent >= 100
      ? 'the full charge applies'
      : '$arrivedFeePercent% of the total applies';
}

/// Extra time that is waiting for, or has had, the expert's answer.
class ExtensionRequest {
  const ExtensionRequest({
    required this.status,
    required this.minutes,
    required this.price,
  });

  /// PENDING, APPROVED, DECLINED, USED or WITHDRAWN.
  final String status;
  final int minutes;
  final double price;
}

class Address {
  const Address({
    required this.id,
    required this.label,
    required this.line1,
    required this.line2,
    this.latitude,
    this.longitude,
  });

  final String id;
  final String label;
  final String line1;
  final String line2;

  /// Set when the customer added the phone's location to this address. The
  /// server uses them for the service area and local prices.
  final double? latitude;
  final double? longitude;

  String get full => '$line1, $line2';
}

class Expert {
  const Expert({
    required this.name,
    required this.rating,
    this.phone = '+91 98765 43210',
    this.id = '',
  });

  final String name;
  final double rating;
  final String phone;

  /// The server's id; empty for demo experts.
  final String id;

  /// A new expert has no rating yet.
  String get ratingLabel => rating > 0 ? rating.toString() : 'New';

  String get initial => name.isEmpty ? 'H' : name.substring(0, 1);

  factory Expert.fromJson(Map<String, dynamic> json) => Expert(
    id: json['id'] as String? ?? '',
    name: json['name'] as String? ?? 'Your expert',
    rating: (json['rating'] as num?)?.toDouble() ?? 0,
    phone: json['phone'] as String? ?? '',
  );
}

/// What the customer picked, before paying.
class BookingDraft {
  const BookingDraft({
    required this.serviceTitle,
    required this.start,
    required this.minutes,
    required this.price,
    required this.originalPrice,
    this.instant = false,
    this.etaMinutes,
    this.expertName,
    this.expertId,
  });

  final String serviceTitle;

  /// When the visit starts; for Instant this is the moment of booking.
  final DateTime start;
  final int minutes;
  final int price;
  final int originalPrice;
  final bool instant;
  final int? etaMinutes;

  /// A specific helper chosen on the Instant screen, if any.
  final String? expertName;
  final String? expertId;

  /// Demo only: with a server the bill comes from the quote.
  Bill get bill => Bill(service: price, original: originalPrice);

  String get durationLabel => '$minutes min';
}

class Booking {
  const Booking({
    required this.id,
    required this.draft,
    required this.address,
    required this.status,
    required this.paidWith,
    required this.checkInOtp,
    required this.checkOutOtp,
    required this.createdAt,
    this.expert,
    this.rating,
    this.favourited = false,
    this.extraMinutes = 0,
    this.extraPaid = 0,
    this.arrivedAt,
    this.startedAt,
    this.extraStar = false,
    this._code,
    this.cancelFee,
    this._bill,
    this.rules = const BookingRules(),
    this.serverStatus = '',
    this.refundAmount,
    this.chargedFee,
    this.extensionRequest,
  });

  final Bill? _bill;
  final BookingRules rules;

  /// The server's own word, e.g. "ASSIGNED"; empty in demo data.
  final String serverStatus;

  /// Set once a cancelled visit has been refunded.
  final double? refundAmount;
  final double? chargedFee;
  final ExtensionRequest? extensionRequest;

  final String id;
  final String? _code;

  /// The short number shown to people, e.g. "HC1002".
  String get code => _code ?? id;

  /// What cancelling now would cost, as the server sees it.
  final double? cancelFee;
  final BookingDraft draft;
  final Address address;
  final BookingStatus status;
  final String paidWith;
  final String checkInOtp;
  final String checkOutOtp;
  final DateTime createdAt;
  final Expert? expert;

  /// 0 until the customer rates; 1 to 5 after, 6 for the "extra mile" star.
  final int? rating;
  final bool favourited;
  final int extraMinutes;
  final int extraPaid;

  /// When the expert reached the door, and when the service began.
  final DateTime? arrivedAt;
  final DateTime? startedAt;

  /// The customer gave the optional "extra mile" star.
  final bool extraStar;

  factory Booking.fromJson(Map<String, dynamic> json) {
    final draft = json['draft'] as Map<String, dynamic>;
    final address = json['address'] as Map<String, dynamic>;
    final expert = json['expert'] as Map<String, dynamic>?;
    final cancellation = json['cancellation'] as Map<String, dynamic>?;
    DateTime? time(Object? value) =>
        value == null ? null : DateTime.parse(value as String).toLocal();
    int whole(Object? value) => (value as num?)?.round() ?? 0;
    return Booking(
      id: json['id'] as String,
      code: json['code'] as String?,
      draft: BookingDraft(
        serviceTitle: draft['serviceTitle'] as String,
        start: time(draft['start'])!,
        minutes: whole(draft['minutes']),
        price: whole(draft['price']),
        originalPrice: whole(draft['originalPrice']),
        instant: draft['instant'] == true,
        etaMinutes: (draft['etaMinutes'] as num?)?.round(),
        expertName: draft['expertName'] as String?,
      ),
      address: Address(
        id: '',
        label: address['label'] as String? ?? '',
        line1: address['line1'] as String? ?? '',
        line2: address['line2'] as String? ?? '',
      ),
      status: switch (json['appStatus']) {
        'arrived' => BookingStatus.arrived,
        'inProgress' => BookingStatus.inProgress,
        'aboutToEnd' => BookingStatus.aboutToEnd,
        'completed' => BookingStatus.completed,
        'cancelled' => BookingStatus.cancelled,
        _ => BookingStatus.confirmed,
      },
      paidWith: json['paidWith'] as String? ?? '',
      checkInOtp: json['checkInOtp'] as String? ?? '',
      checkOutOtp: json['checkOutOtp'] as String? ?? '',
      createdAt: time(json['createdAt'])!,
      expert: expert == null ? null : Expert.fromJson(expert),
      rating: (json['rating'] as num?)?.round(),
      extraStar: json['extraStar'] == true,
      favourited: json['favourited'] == true,
      extraMinutes: whole(json['extraMinutes']),
      extraPaid: whole(json['extraPaid']),
      arrivedAt: time(json['arrivedAt']),
      startedAt: time(json['startedAt']),
      cancelFee: (cancellation?['fee'] as num?)?.toDouble(),
      bill: json['bill'] == null
          ? null
          : Bill.fromJson(json['bill'] as Map<String, dynamic>),
      rules: BookingRules.fromJson(json['terms'] as Map<String, dynamic>?),
      serverStatus: json['status'] as String? ?? '',
      refundAmount: (json['refundAmount'] as num?)?.toDouble(),
      chargedFee: (json['cancelFee'] as num?)?.toDouble(),
      extensionRequest: switch (json['extensionRequest']) {
        final Map<String, dynamic> r => ExtensionRequest(
          status: r['status'] as String,
          minutes: whole(r['minutes']),
          price: (r['price'] as num).toDouble(),
        ),
        _ => null,
      },
    );
  }

  Bill get bill => _bill ?? draft.bill;
  int get totalMinutes => draft.minutes + extraMinutes;
  DateTime get start => draft.start;
  DateTime get end => start.add(Duration(minutes: totalMinutes));

  /// When the running service ends; falls back to the scheduled end.
  DateTime get serviceEnd =>
      (startedAt ?? start).add(Duration(minutes: totalMinutes));

  bool get isActive =>
      status == BookingStatus.confirmed ||
      status == BookingStatus.arrived ||
      status == BookingStatus.inProgress ||
      status == BookingStatus.aboutToEnd;

  Booking copyWith({
    BookingStatus? status,
    Expert? expert,
    int? rating,
    bool? favourited,
    int? extraMinutes,
    int? extraPaid,
    DateTime? arrivedAt,
    DateTime? startedAt,
    bool? extraStar,
  }) => Booking(
    id: id,
    code: _code,
    cancelFee: cancelFee,
    bill: _bill,
    rules: rules,
    serverStatus: serverStatus,
    refundAmount: refundAmount,
    chargedFee: chargedFee,
    extensionRequest: extensionRequest,
    draft: draft,
    address: address,
    status: status ?? this.status,
    paidWith: paidWith,
    checkInOtp: checkInOtp,
    checkOutOtp: checkOutOtp,
    createdAt: createdAt,
    expert: expert ?? this.expert,
    rating: rating ?? this.rating,
    favourited: favourited ?? this.favourited,
    extraMinutes: extraMinutes ?? this.extraMinutes,
    extraPaid: extraPaid ?? this.extraPaid,
    arrivedAt: arrivedAt ?? this.arrivedAt,
    startedAt: startedAt ?? this.startedAt,
    extraStar: extraStar ?? this.extraStar,
  );
}
