import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/errors/app_exception.dart';
import '../../../core/media/photo_picker.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/task_art.dart';
import '../../auth/data/session.dart';
import '../../earnings/data/earnings_store.dart';
import '../../rewards/data/rewards_store.dart';
import '../domain/job.dart';
import 'demo_jobs.dart';

typedef _Json = Map<String, dynamic>;

/// How long after going online the demo sends an offer, how long the expert
/// has to answer it, and how often a server is asked for one.
class JobTiming {
  const JobTiming({
    this.firstOffer = const Duration(seconds: 4),
    this.answerWithin = const Duration(seconds: 30),
    this.pollEvery = const Duration(seconds: 5),
  });

  final Duration firstOffer;
  final Duration answerWithin;
  final Duration pollEvery;
}

final jobTimingProvider = Provider<JobTiming>((ref) => const JobTiming());

class WorkState {
  const WorkState({
    this.online = false,
    this.offer,
    this.active,
    this.stage = JobStage.onTheWay,
    this.offered = 0,
    this.jobsToday = 0,
    this.earnedToday = 0,
    this.minutesToday = 0,
    this.startedAt,
    this.doneTasks = const {},
    this.beforePhoto = false,
    this.afterPhoto = false,
    this.stale = false,
  });

  /// The last check with the server failed, so the job may have changed.
  final bool stale;

  /// When work began on the active job.
  final DateTime? startedAt;
  final Set<HomeTask> doneTasks;
  final bool beforePhoto;
  final bool afterPhoto;

  final bool online;

  /// A request waiting for accept or decline.
  final Job? offer;

  /// The accepted job.
  final Job? active;
  final JobStage stage;
  final int offered;
  final int jobsToday;
  final int earnedToday;
  final int minutesToday;

  /// Waiting for the next request.
  bool get searching => online && offer == null && active == null;
}

class WorkNotifier extends Notifier<WorkState> {
  /// While finishing, the server no longer lists the job as active.
  bool _finishing = false;

  @override
  WorkState build() {
    if (watchSignedIn(ref)) Future.microtask(restore);
    return const WorkState();
  }

  Backend? get _backend => ref.read(backendProvider);

  WorkState _with({
    bool? online,
    Job? Function()? offer,
    Job? Function()? active,
    JobStage? stage,
    int? offered,
    int? jobsToday,
    int? earnedToday,
    int? minutesToday,
    DateTime? startedAt,
    Set<HomeTask>? doneTasks,
    bool? beforePhoto,
    bool? afterPhoto,
    bool? stale,
  }) => WorkState(
    stale: stale ?? state.stale,
    online: online ?? state.online,
    offer: offer != null ? offer() : state.offer,
    active: active != null ? active() : state.active,
    stage: stage ?? state.stage,
    offered: offered ?? state.offered,
    jobsToday: jobsToday ?? state.jobsToday,
    earnedToday: earnedToday ?? state.earnedToday,
    minutesToday: minutesToday ?? state.minutesToday,
    startedAt: startedAt ?? state.startedAt,
    doneTasks: doneTasks ?? state.doneTasks,
    beforePhoto: beforePhoto ?? state.beforePhoto,
    afterPhoto: afterPhoto ?? state.afterPhoto,
  );

  /// Picks up where the server says the expert is: online, mid-job, and how
  /// today has gone.
  Future<void> restore() async {
    final backend = _backend;
    if (backend == null) return;
    try {
      final me = await backend.get('/experts/me') as _Json;
      state = _with(online: me['online'] == true);
      await refreshToday();
      final job = await backend.get('/experts/me/jobs/active');
      if (job != null) _applyJob(job);
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  Future<void> refreshToday() async {
    final backend = _backend;
    if (backend == null) return;
    final today = await backend.get('/experts/me/today') as _Json;
    state = _with(
      jobsToday: (today['jobsToday'] as num).round(),
      earnedToday: (today['earnedToday'] as num).round(),
      minutesToday: (today['minutesToday'] as num).round(),
    );
  }

  void _applyJob(Object? data) {
    final json = data! as _Json;
    final started = json['startedAt'] as String?;
    state = WorkState(
      online: state.online,
      active: Job.fromJson(json),
      stage:
          JobStage.values.where((s) => s.name == json['stage']).firstOrNull ??
          JobStage.onTheWay,
      offered: state.offered,
      jobsToday: state.jobsToday,
      earnedToday: state.earnedToday,
      minutesToday: state.minutesToday,
      startedAt: started == null ? null : DateTime.parse(started).toLocal(),
      doneTasks: Job.tasksNamed(json['doneTasks']).toSet(),
      beforePhoto: json['beforePhoto'] == true,
      afterPhoto: json['afterPhoto'] == true,
    );
  }

  /// Notices what the server changed about the active job: it was taken away,
  /// or the customer asked for or paid for extra time. A failed check marks
  /// what is shown as old; the next one tries again.
  Future<void> syncJob() async {
    final backend = _backend;
    bool idle() =>
        _finishing || state.active == null || state.stage == JobStage.completed;
    if (backend == null || idle()) return;
    final id = state.active!.id;
    try {
      final job = await backend.get('/experts/me/jobs/active') as _Json?;
      if (idle() || state.active!.id != id) return;
      if (job == null || job['id'] != id) {
        state = _with(active: () => null, stale: false);
        ref
            .read(loadErrorProvider.notifier)
            .report(
              const AppException('JOB_ENDED', 'This job is no longer yours'),
            );
        return;
      }
      state = _with(active: () => Job.fromJson(job), stale: false);
    } on AppException {
      state = _with(stale: true);
    }
  }

  Future<void> setOnline(bool online) async {
    final backend = _backend;
    if (backend != null) {
      await backend.put('/experts/me/availability', {'online': online});
    }
    state = _with(online: online, offer: online ? null : () => null);
  }

  /// Demo only.
  void sendOffer() {
    if (!state.searching) return;
    state = _with(
      offer: () => demoJobs[state.offered % demoJobs.length],
      offered: state.offered + 1,
    );
  }

  /// Asks the server whether a visit is waiting for this expert. Failures are
  /// ignored: the next poll tries again.
  Future<void> pollOffer() async {
    final backend = _backend;
    if (backend == null || !state.searching) return;
    try {
      final data = await backend.get('/experts/me/offers/current') as _Json?;
      if (data == null || !state.searching) return;
      final job = Job.fromJson(
        data['job'] as _Json,
        offerId: data['offerId'] as String,
        answerWithin: Duration(
          seconds: (data['answerWithinSeconds'] as num).round(),
        ),
      );
      state = _with(offer: () => job, offered: state.offered + 1);
    } on AppException catch (e) {
      // The server may have taken the expert off duty.
      if (e.code == 'KYC_REQUIRED') state = _with(online: false);
    }
  }

  Future<void> decline() async {
    final offer = state.offer;
    state = _with(offer: () => null);
    final backend = _backend;
    if (backend == null || offer?.offerId == null) return;
    await backend.post('/experts/me/offers/${offer!.offerId}/decline');
  }

  Future<void> accept() async {
    final job = state.offer;
    if (job == null) return;
    final backend = _backend;
    if (backend != null) {
      try {
        _applyJob(
          await backend.post('/experts/me/offers/${job.offerId}/accept'),
        );
      } catch (_) {
        state = _with(offer: () => null);
        rethrow;
      }
      return;
    }
    state = _with(
      offer: () => null,
      active: () => job,
      stage: JobStage.onTheWay,
      doneTasks: const {},
      beforePhoto: false,
      afterPhoto: false,
    );
  }

  String get _jobPath => '/experts/me/jobs/${state.active!.id}';

  Future<void> arrive() async {
    final backend = _backend;
    if (backend == null) {
      state = _with(stage: JobStage.arrived);
      return;
    }
    _applyJob(await backend.post('$_jobPath/arrive'));
  }

  /// [code] is the customer's start code; the server checks it.
  Future<void> start([String code = '']) async {
    final backend = _backend;
    if (backend == null) {
      state = _with(stage: JobStage.working, startedAt: DateTime.now());
      return;
    }
    _applyJob(await backend.post('$_jobPath/start', {'code': code}));
  }

  Future<void> toggleTask(HomeTask task) async {
    final before = state.doneTasks;
    final done = before.contains(task)
        ? ({...before}..remove(task))
        : {...before, task};
    state = _with(doneTasks: done);
    final backend = _backend;
    if (backend == null) return;
    try {
      await backend.put('$_jobPath/tasks', {
        'doneTasks': [for (final t in done) t.name],
      });
    } catch (_) {
      state = _with(doneTasks: before);
      rethrow;
    }
  }

  /// Demo only: pretends the photo was taken.
  void addBeforePhoto() => state = _with(beforePhoto: true);

  void addAfterPhoto() => state = _with(afterPhoto: true);

  /// Uploads the picture of the home before or after the work.
  Future<void> sendPhoto(Photo photo, {required bool after}) async {
    _applyJob(
      await _backend!.post(
        '$_jobPath/photos/${after ? 'after' : 'before'}',
        photoForm(photo),
      ),
    );
  }

  /// Says yes or no to the extra time the customer asked for.
  Future<void> answerExtension(bool approve) async {
    final json = await _backend!.post('$_jobPath/extension', {
      'approve': approve,
    }) as _Json;
    state = _with(active: () => Job.fromJson(json));
  }

  /// Nobody opened the door. The server enforces the waiting time.
  Future<void> reportCustomerAbsent() async {
    await _backend!.post('$_jobPath/customer-no-show');
  }

  /// Leaves the job screen once a no-show is reported (and any photos sent).
  void leaveJob() => state = _with(active: () => null);

  /// Tells the safety desk the expert does not feel safe on this job.
  Future<void> reportUnsafe() async {
    await _backend!.post('/safety/bookings/${state.active!.id}/check-in', {
      'safe': false,
    });
  }

  /// Finishes the job and credits pay and coins. [code] is the customer's
  /// finishing code, needed only when the booking asks for it.
  Future<void> complete([String? code]) async {
    final job = state.active;
    if (job == null || state.stage == JobStage.completed) return;
    final backend = _backend;
    if (backend != null) {
      _finishing = true;
      try {
        _applyJob(
          await backend.post('$_jobPath/complete', <String, dynamic>{
            'checkOutCode': ?code,
          }),
        );
      } finally {
        _finishing = false;
      }
      // The job is done even if refreshing the totals fails.
      try {
        await refreshToday();
        await ref.read(sessionProvider.notifier).reload();
      } catch (e) {
        ref.read(loadErrorProvider.notifier).report(e);
      }
      await ref.read(earningsProvider.notifier).refresh();
      return;
    }
    ref.read(earningsProvider.notifier).addJob(job.pay);
    ref.read(rewardsProvider.notifier).add(job.coins);
    state = _with(
      stage: JobStage.completed,
      jobsToday: state.jobsToday + 1,
      earnedToday: state.earnedToday + job.pay,
      minutesToday: state.minutesToday + job.durationMinutes,
    );
  }

  Future<void> rateCustomer(int stars) async {
    await _backend?.post('$_jobPath/customer-rating', {'stars': stars});
  }

  /// Leaves the finished (or cancelled) job and goes back to searching.
  void clearJob() => state = _with(active: () => null);

  /// The server ended the shift (emergency logout).
  void wentOffDuty() =>
      state = _with(online: false, offer: () => null, active: () => null);

  void reset() => state = const WorkState();
}

final workProvider = NotifierProvider<WorkNotifier, WorkState>(
  WorkNotifier.new,
);
