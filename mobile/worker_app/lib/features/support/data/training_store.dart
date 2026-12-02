import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';

typedef _Json = Map<String, dynamic>;

class Course {
  const Course(this.id, this.title, this.minutes, this.lessons);

  final String id;
  final String title;
  final int minutes;
  final List<String> lessons;
}

/// The demo courses.
const courses = <Course>[
  Course('safety', 'Staying safe at work', 8, [
    'Before you enter a home',
    'Using SOS',
    'Saying no politely',
  ]),
  Course('kitchen', 'A spotless kitchen', 12, [
    'Order of cleaning',
    'Greasy surfaces',
    'Fridge hygiene',
  ]),
  Course('manners', 'Greeting customers', 5, [
    'Your first minute',
    'Asking about preferences',
  ]),
];

class CourseListNotifier extends Notifier<List<Course>> {
  @override
  List<Course> build() =>
      ref.watch(backendProvider) == null ? courses : const [];

  void set(List<Course> list) => state = list;
}

/// The courses on offer.
final courseListProvider = NotifierProvider<CourseListNotifier, List<Course>>(
  CourseListNotifier.new,
);

/// Number of lessons finished per course id.
class TrainingNotifier extends Notifier<Map<String, int>> {
  @override
  Map<String, int> build() {
    if (ref.watch(backendProvider) == null) return const {'safety': 2};
    if (watchSignedIn(ref)) Future.microtask(refresh);
    return const {};
  }

  Backend? get _backend => ref.read(backendProvider);

  void _apply(Object? data) {
    final list = (data! as List).cast<_Json>();
    ref.read(courseListProvider.notifier).set([
      for (final c in list)
        Course(
          c['id'] as String,
          c['title'] as String,
          (c['minutes'] as num).round(),
          (c['lessons'] as List).cast<String>(),
        ),
    ]);
    state = {
      for (final c in list)
        c['id'] as String: (c['lessonsDone'] as num).round(),
    };
  }

  Future<void> refresh() async {
    final backend = _backend;
    if (backend == null) return;
    try {
      _apply(await backend.get('/experts/me/courses'));
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  Future<void> finishLesson(Course course) async {
    final backend = _backend;
    if (backend != null) {
      _apply(await backend.post('/experts/me/courses/${course.id}/lessons'));
      return;
    }
    final done = state[course.id] ?? 0;
    if (done < course.lessons.length) state = {...state, course.id: done + 1};
  }
}

final trainingProvider = NotifierProvider<TrainingNotifier, Map<String, int>>(
  TrainingNotifier.new,
);
