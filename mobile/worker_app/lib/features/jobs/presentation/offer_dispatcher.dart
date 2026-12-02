import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:material_ui/material_ui.dart';

import '../../../app/router/routes.dart';
import '../../../core/errors/app_exception.dart';
import '../../../core/network/backend.dart';
import '../../../shared/widgets/guard.dart';
import '../data/work_store.dart';
import '../domain/job.dart';
import 'job_offer_sheet.dart';

/// Wraps the signed-in shell so requests arrive on any tab. In the demo an
/// offer turns up a few seconds after the expert starts searching; with a
/// server it is asked every few seconds.
class OfferDispatcher extends ConsumerStatefulWidget {
  const OfferDispatcher({super.key, required this.child});

  final Widget child;

  @override
  ConsumerState<OfferDispatcher> createState() => _OfferDispatcherState();
}

class _OfferDispatcherState extends ConsumerState<OfferDispatcher> {
  Timer? _nextOffer;
  Timer? _poll;
  bool _offerOpen = false;

  @override
  void initState() {
    super.initState();
    if (ref.read(backendProvider) != null) {
      _poll = Timer.periodic(ref.read(jobTimingProvider).pollEvery, (_) {
        final work = ref.read(workProvider.notifier);
        work.pollOffer();
        work.syncJob();
      });
    }
    WidgetsBinding.instance.addPostFrameCallback(
      (_) => _react(ref.read(workProvider)),
    );
  }

  void _react(WorkState work) {
    if (!mounted) return;
    if (work.searching && ref.read(backendProvider) == null) {
      _nextOffer ??= Timer(ref.read(jobTimingProvider).firstOffer, () {
        _nextOffer = null;
        if (mounted) ref.read(workProvider.notifier).sendOffer();
      });
    } else {
      _nextOffer?.cancel();
      _nextOffer = null;
    }
    if (work.offer != null && !_offerOpen) _showOffer(work.offer!);
  }

  Future<void> _showOffer(Job job) async {
    _offerOpen = true;
    HapticFeedback.heavyImpact();
    final accepted = await showJobOffer(context, job);
    _offerOpen = false;
    if (!mounted) return;
    final work = ref.read(workProvider.notifier);
    if (accepted) {
      if (await guard(context, work.accept) && mounted) {
        context.push(Routes.job);
      }
    } else {
      try {
        await work.decline();
      } on AppException {
        // An offer that already expired needs no answer.
      }
    }
  }

  @override
  void dispose() {
    _nextOffer?.cancel();
    _poll?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    ref.listen(workProvider, (_, next) => _react(next));
    return widget.child;
  }
}
