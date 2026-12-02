import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/backend.dart';
import '../../auth/data/session.dart';
import '../../booking/domain/booking.dart';

/// The customer's saved addresses and which one is selected.
class AddressState {
  const AddressState({required this.addresses, required this.selectedId});

  final List<Address> addresses;
  final String selectedId;

  /// Stands in while nothing has been saved yet; its id is empty.
  static const none = Address(
    id: '',
    label: 'Add address',
    line1: 'Tell us where to come',
    line2: '',
  );

  Address get selected => addresses.firstWhere(
    (a) => a.id == selectedId,
    orElse: () => addresses.isEmpty ? none : addresses.first,
  );
}

const _home = Address(
  id: 'home',
  label: 'Home',
  line1: 'B104, Sai Prasad Enclave, 36 Kamothe Marg',
  line2: 'Shalome CHS, Sector 8, Kamothe, Panvel, Maharashtra 410209',
);

class AddressNotifier extends Notifier<AddressState> {
  static const _path = '/users/me/addresses';

  int _seq = 0;

  @override
  AddressState build() {
    if (ref.watch(backendProvider) == null) {
      return const AddressState(addresses: [_home], selectedId: 'home');
    }
    if (ref.watch(sessionProvider.select((s) => s.phone)) != null) {
      Future.microtask(refresh);
    }
    return const AddressState(addresses: [], selectedId: '');
  }

  Backend? get _backend => ref.read(backendProvider);

  Future<void> refresh() async {
    try {
      _apply(await _backend?.get(_path));
    } catch (e) {
      ref.read(loadErrorProvider.notifier).report(e);
    }
  }

  /// Every address call answers with the whole list.
  void _apply(Object? data) {
    if (data is! List) return;
    final list = data.cast<Map<String, dynamic>>();
    final addresses = [
      for (final a in list)
        Address(
          id: a['id'] as String,
          label: a['label'] as String? ?? 'Other',
          line1: a['line1'] as String? ?? '',
          line2: a['line2'] as String? ?? '',
        ),
    ];
    var selected = '';
    for (final a in list) {
      if (a['selected'] == true) selected = a['id'] as String;
    }
    state = AddressState(addresses: addresses, selectedId: selected);
  }

  Map<String, dynamic> _body(String label, String line1, String line2) => {
    'label': label,
    'line1': line1,
    'line2': line2,
  };

  Future<void> select(String id) async {
    final backend = _backend;
    final before = state;
    state = AddressState(addresses: state.addresses, selectedId: id);
    if (backend == null) return;
    try {
      _apply(await backend.put('$_path/$id/select'));
    } catch (_) {
      state = before;
      rethrow;
    }
  }

  Future<void> add({
    required String label,
    required String line1,
    required String line2,
  }) async {
    final backend = _backend;
    if (backend != null) {
      _apply(await backend.post(_path, _body(label, line1, line2)));
      return;
    }
    _seq += 1;
    final a = Address(id: 'a$_seq', label: label, line1: line1, line2: line2);
    state = AddressState(addresses: [...state.addresses, a], selectedId: a.id);
  }

  Future<void> update(Address a) async {
    final backend = _backend;
    if (backend != null) {
      _apply(
        await backend.put('$_path/${a.id}', _body(a.label, a.line1, a.line2)),
      );
      return;
    }
    state = AddressState(
      addresses: [for (final x in state.addresses) x.id == a.id ? a : x],
      selectedId: state.selectedId,
    );
  }

  Future<void> remove(String id) async {
    final backend = _backend;
    if (backend != null) {
      _apply(await backend.delete('$_path/$id'));
      return;
    }
    final left = [
      for (final a in state.addresses)
        if (a.id != id) a,
    ];
    if (left.isEmpty) return; // keep at least one address
    state = AddressState(
      addresses: left,
      selectedId: state.selectedId == id ? left.first.id : state.selectedId,
    );
  }
}

final addressProvider = NotifierProvider<AddressNotifier, AddressState>(
  AddressNotifier.new,
);

/// The address bookings are made for.
final selectedAddressProvider = Provider<Address>(
  (ref) => ref.watch(addressProvider).selected,
);
