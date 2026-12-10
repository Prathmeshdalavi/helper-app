import '../../../shared/widgets/task_art.dart';

class Job {
  const Job({
    required this.id,
    required this.service,
    required this.customer,
    required this.area,
    required this.address,
    required this.distanceKm,
    required this.etaMinutes,
    required this.durationMinutes,
    required this.pay,
    required this.coins,
    required this.tasks,
    required this.note,
    this.offerId,
    this.answerWithin,
    this.completionCodeRequired = false,
    this.extraRequested,
  });

  /// The customer's finishing code must be sent with this job.
  final bool completionCodeRequired;

  /// Extra minutes the customer is waiting to hear about.
  final int? extraRequested;

  final String id;
  final String service;

  /// Empty until the job is accepted.
  final String customer;
  final String area;

  /// Shown only after the job is accepted.
  final String address;

  /// 0 when the server does not know where the expert is.
  final double distanceKm;
  final int etaMinutes;
  final int durationMinutes;
  final int pay;
  final int coins;
  final List<HomeTask> tasks;
  final String note;

  /// Set while the job is only an offer.
  final String? offerId;

  /// How long is left to answer the offer.
  final Duration? answerWithin;

  factory Job.fromJson(
    Map<String, dynamic> json, {
    String? offerId,
    Duration? answerWithin,
  }) {
    int whole(Object? value) => (value as num?)?.round() ?? 0;
    final customer = json['customer'] as String? ?? '';
    return Job(
      id: json['id'] as String,
      service: json['service'] as String? ?? 'Home help',
      customer: customer,
      area: json['area'] as String? ?? '',
      address: json['address'] as String? ?? '',
      distanceKm: (json['distanceKm'] as num?)?.toDouble() ?? 0,
      etaMinutes: whole(json['etaMinutes']),
      durationMinutes: whole(json['durationMinutes']),
      pay: whole(json['pay']),
      coins: whole(json['coins']),
      tasks: tasksNamed(json['tasks']),
      note: json['note'] as String? ?? '',
      offerId: offerId,
      answerWithin: answerWithin,
      completionCodeRequired: json['completionCodeRequired'] == true,
      extraRequested: switch (json['extensionRequest']) {
        {'status': 'PENDING', 'minutes': final num m} => m.round(),
        _ => null,
      },
    );
  }

  /// The tasks the app knows among the server's names.
  static List<HomeTask> tasksNamed(Object? names) => [
    for (final name in (names as List?) ?? const [])
      ...HomeTask.values.where((t) => t.name == name),
  ];
}

/// The steps of an accepted job, in order.
enum JobStage {
  onTheWay('On the way'),
  arrived('At the door'),
  working('Working'),
  completed('Done');

  const JobStage(this.label);
  final String label;
}
