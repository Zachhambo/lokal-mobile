import 'package:flick/features/konnekted/discovery_shelf_layout.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() => SharedPreferences.setMockInitialValues({}));

  test('every provider is shown until the listener hides one', () async {
    expect(await const DiscoveryProviderVisibilityStore().readHidden(), isEmpty);
  });

  test('hidden providers persist and can be shown again', () async {
    const store = DiscoveryProviderVisibilityStore();
    await store.writeHidden({'spotify', 'lastfm'});
    expect(await store.readHidden(), {'spotify', 'lastfm'});
    await store.writeHidden({'lastfm'});
    expect(await store.readHidden(), {'lastfm'});
  });
}
