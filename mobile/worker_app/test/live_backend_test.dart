// Drives the app's data layer against a running development backend, with a
// customer and an administrator on the other side of a whole job.
// Skipped unless LIVE_API, OTP_LOG (the backend's console log) and
// ADMIN_PHONE (one of the backend's ADMIN_PHONES) are set:
//   $env:LIVE_API="http://localhost:8080/api/v1"; $env:OTP_LOG="server.log"
//   $env:ADMIN_PHONE="9000000001"
//   flutter test test/live_backend_test.dart
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:worker_app/core/errors/app_exception.dart';
import 'package:worker_app/core/media/photo_picker.dart';
import 'package:worker_app/core/network/backend.dart';
import 'package:worker_app/features/auth/data/auth_repository.dart';
import 'package:worker_app/features/auth/data/session.dart';
import 'package:worker_app/features/benefits/data/nominee_store.dart';
import 'package:worker_app/features/earnings/data/earnings_store.dart';
import 'package:worker_app/features/jobs/data/work_store.dart';
import 'package:worker_app/features/jobs/domain/job.dart';
import 'package:worker_app/features/onboarding/data/kyc_store.dart';
import 'package:worker_app/features/onboarding/domain/kyc.dart';
import 'package:worker_app/features/refer/data/refer_store.dart';
import 'package:worker_app/features/rewards/data/rewards_store.dart';
import 'package:worker_app/features/shifts/data/shift_store.dart';
import 'package:worker_app/features/shop/data/shop_store.dart';
import 'package:worker_app/features/support/data/training_store.dart';

import 'live_support.dart';

String _newPhone() => '7${100000000 + Random().nextInt(899999999)}';

final Photo _photo = (
  bytes: Uint8List.fromList([0x89, 0x50, 0x4E, 0x47, 13, 10, 26, 10, 1, 2]),
  name: 'photo.png',
);

typedef _Json = Map<String, dynamic>;

void main() {
  final url = Platform.environment['LIVE_API'];
  final log = Platform.environment['OTP_LOG'];
  final adminPhone = Platform.environment['ADMIN_PHONE'];
  final ready = url != null && log != null && adminPhone != null;

  test(
    'a new expert signs up, is verified, works a job and gets paid',
    () async {
      // The administrator.
      final admin = liveBackend(url!, MemoryTokens());
      await admin.post('/auth/send-otp', {'phone': adminPhone});
      await admin.saveTokens(
        await admin.post('/auth/admin/verify-otp', {
          'phone': adminPhone,
          'otp': await otpFor(log!, adminPhone!),
        }) as _Json,
      );

      // Visits left waiting by earlier runs would be offered first.
      final waiting = await admin.get(
        '/admin/bookings',
        query: {'status': 'CONFIRMED'},
      ) as List;
      for (final b in waiting.cast<_Json>()) {
        await admin.post('/admin/bookings/${b['id']}/cancel', {
          'reason': 'Test clean-up',
        });
      }

      final tokens = MemoryTokens();
      final container = ProviderContainer(
        overrides: [
          backendProvider.overrideWithValue(liveBackend(url, tokens)),
        ],
      );
      addTearDown(container.dispose);
      final read = container.read;
      // Keep the stores alive, as the screens would.
      for (final p in [
        sessionProvider,
        kycProvider,
        workProvider,
        earningsProvider,
        rewardsProvider,
        shiftProvider,
        shopCatalogProvider,
        ordersProvider,
        courseListProvider,
        trainingProvider,
        referProvider,
        policyProvider,
        nomineeProvider,
        loadErrorProvider,
      ]) {
        container.listen(p, (_, _) {});
      }

      // Sign up.
      final phone = _newPhone();
      await read(authRepositoryProvider).sendOtp(phone);
      final session = read(sessionProvider.notifier);
      await session.verifyOtp(phone, await otpFor(log, phone));
      expect(read(sessionProvider).phone, phone);
      expect(read(sessionProvider).profileComplete, isFalse);

      await session.setLanguage('Hindi');
      await session.setProfile(
        name: 'Live Expert',
        area: 'Koramangala',
        skills: ['mopping', 'dusting', 'dishes', 'surfaces'],
      );
      expect(read(sessionProvider).profileComplete, isTrue);
      expect(read(sessionProvider).language, 'Hindi');

      final work = read(workProvider.notifier);
      await expectLater(
        work.setOnline(true),
        throwsA(
          isA<AppException>().having((e) => e.code, 'code', 'KYC_REQUIRED'),
        ),
      );

      // Documents, reviewed by the administrator.
      for (final doc in [KycDoc.aadhaar, KycDoc.photo, KycDoc.police]) {
        await read(kycProvider.notifier).send(doc, _photo);
        expect(read(kycProvider)[doc], DocStatus.inReview);
        await admin.put('/admin/kyc/${tokens.userId}/${doc.name}', {
          'status': 'verified',
        });
      }
      await read(kycProvider.notifier).refresh();
      expect(read(kycProvider)[KycDoc.aadhaar], DocStatus.verified);
      await work.setOnline(true);
      expect(read(workProvider).online, isTrue);

      // A customer books an instant visit.
      final customerTokens = MemoryTokens();
      final customer = liveBackend(url, customerTokens);
      final customerPhone = _newPhone();
      await customer.post('/auth/send-otp', {'phone': customerPhone});
      await customer.saveTokens(
        await customer.post('/auth/verify-otp', {
          'phone': customerPhone,
          'otp': await otpFor(log, customerPhone),
          'name': 'Live Customer',
        }) as _Json,
      );
      await customer.post('/users/me/addresses', {
        'label': 'Home',
        'line1': '12 Lake View',
        'line2': 'Koramangala, Bengaluru',
        'latitude': 19.033,
        'longitude': 73.0297,
      });
      final topUp = await customer.post('/wallet/topups', {
        'amount': 600,
        'payment': {'method': 'UPI', 'upiApp': 'gpay'},
      }, Backend.newKey()) as _Json;
      await customer.post('/payments/${topUp['id']}/sandbox-complete', {
        'success': true,
      });
      final booking = await customer.post('/bookings', {
        'kind': 'INSTANT',
        'serviceTitle': 'Cleaning',
        'minutes': 60,
      }, Backend.newKey()) as _Json;
      final bookingId = booking['id'] as String;
      await customer.post('/bookings/$bookingId/pay', {
        'method': 'WALLET',
      }, Backend.newKey());

      // The offer reaches the expert, who accepts.
      for (var i = 0; i < 20 && read(workProvider).offer == null; i++) {
        await work.pollOffer();
        await Future<void>.delayed(const Duration(milliseconds: 500));
      }
      final offer = read(workProvider).offer;
      expect(offer, isNotNull);
      expect(offer!.id, bookingId);
      expect(offer.customer, isEmpty);
      expect(offer.address, isEmpty);
      expect(offer.tasks, isNotEmpty);
      expect(offer.answerWithin, isNotNull);
      await work.accept();
      expect(read(workProvider).active!.address, contains('12 Lake View'));
      expect(read(workProvider).stage, JobStage.onTheWay);

      // Arrive, check in with the customer's code, work and finish.
      await work.arrive();
      expect(read(workProvider).stage, JobStage.arrived);
      await work.sendPhoto(_photo, after: false);
      expect(read(workProvider).beforePhoto, isTrue);
      final seen = await customer.get('/bookings/$bookingId') as _Json;
      final code = seen['checkInOtp'] as String;
      await expectLater(
        work.start(code == '0000' ? '1111' : '0000'),
        throwsA(
          isA<AppException>().having((e) => e.code, 'code', 'CODE_INVALID'),
        ),
      );
      await work.start(code);
      expect(read(workProvider).stage, JobStage.working);
      expect(read(workProvider).startedAt, isNotNull);
      for (final task in read(workProvider).active!.tasks) {
        await work.toggleTask(task);
      }
      await work.sendPhoto(_photo, after: true);
      // Reopening the app picks the job up where it was.
      work.reset();
      await work.restore();
      expect(read(workProvider).stage, JobStage.working);
      expect(read(workProvider).afterPhoto, isTrue);
      await work.syncJob();
      expect(read(workProvider).active, isNotNull);

      await work.complete();
      expect(read(workProvider).stage, JobStage.completed);
      expect(read(workProvider).jobsToday, 1);
      expect(read(workProvider).earnedToday, greaterThan(0));
      expect(read(earningsProvider).month.jobs, greaterThan(0));
      await work.rateCustomer(5);
      work.clearJob();

      // Earnings and payout.
      final earnings = read(earningsProvider.notifier);
      await earnings.saveAccount({'kind': 'UPI', 'upiId': 'live@okbank'});
      expect(read(earningsProvider).payoutAccount, contains('@okbank'));
      await admin.post('/admin/experts/${tokens.userId}/earnings', {
        'type': 'INCENTIVE',
        'amount': 2000,
      }, Backend.newKey());
      await earnings.refresh();
      expect(read(earningsProvider).earlyLimit, greaterThanOrEqualTo(500));
      await earnings.requestEarly(500);
      expect(read(earningsProvider).month.earlyPayout, 500);
      expect(read(earningsProvider).payouts, isNotEmpty);
      earnings.monthBack(1);
      await Future<void>.delayed(const Duration(seconds: 1));
      expect(read(earningsProvider).past, contains(1));

      // Shifts.
      final shifts = read(shiftProvider.notifier);
      await shifts.refresh();
      await shifts.markTomorrow(true);
      expect(read(shiftProvider).tomorrowPresent, isTrue);
      final leaveDay = DateTime.now().add(const Duration(days: 10));
      await shifts.requestLeave(leaveDay, leaveDay, 'Family');
      expect(read(shiftProvider).leaves, hasLength(1));
      final overtimeDay = DateTime.now().add(const Duration(days: 3));
      await admin.post('/admin/overtime-slots', {
        'day': overtimeDay.toIso8601String().substring(0, 10),
        'startTime': '18:00',
        'endTime': '21:00',
        'pay': 450,
        'capacity': 50,
      });
      await shifts.refresh();
      final slot = read(shiftProvider).slots.firstWhere((s) => !s.full);
      await shifts.toggleOvertime(slot.id);
      expect(read(shiftProvider).overtime, contains(slot.id));
      await shifts.toggleOvertime(slot.id);
      expect(read(shiftProvider).overtime, isNot(contains(slot.id)));

      // Shop, training, referrals and nominee.
      await read(ordersProvider.notifier).refresh();
      final item = read(shopCatalogProvider)
          .firstWhere((i) => !i.soldOut && i.price <= 100);
      await read(ordersProvider.notifier).place(item);
      expect(read(ordersProvider), contains(item.id));
      await read(trainingProvider.notifier).refresh();
      final course = read(courseListProvider).first;
      await read(trainingProvider.notifier).finishLesson(course);
      expect(read(trainingProvider)[course.id], 1);
      await read(referProvider.notifier).invite('Asha', _newPhone());
      expect(read(referProvider).single.status, 'Invited');
      await read(nomineeProvider.notifier).save('Ravi', 'Spouse');
      expect(read(nomineeProvider)!.relation, 'Spouse');

      // The screens that only read.
      final backend = read(backendProvider)!;
      final month = DateTime.now().toIso8601String().substring(0, 7);
      final coins = await backend.get(
        '/experts/me/coins',
        query: {'month': month},
      ) as _Json;
      expect(coins['days'], isA<List<Object?>>());
      expect(await backend.get('/experts/me/ratings'), hasLength(4));
      final news = await backend.get('/experts/me/updates') as _Json;
      expect(news['stories'], isNotEmpty);
      expect(
        await backend.get('/experts/hospitals', query: {'q': ''}),
        isA<List<Object?>>(),
      );
      await backend.post('/experts/me/sos', <String, dynamic>{});

      // Emergency logout ends the shift.
      await shifts.logOutEarly('I am unwell');
      work.wentOffDuty();
      expect(read(shiftProvider).loggedOutEarly, isTrue);

      // A stored session reopens; an expired access token is refreshed.
      tokens.access = 'expired';
      expect(await session.restore(), isTrue);
      expect(tokens.access, isNot('expired'));
      expect(read(rewardsProvider), read(sessionProvider).coins);

      expect(read(loadErrorProvider)?.message, isNull);
      session.signOut();
      expect(read(sessionProvider).signedIn, isFalse);
    },
    skip: ready ? false : 'Needs a running backend',
    timeout: const Timeout(Duration(minutes: 3)),
  );
}
