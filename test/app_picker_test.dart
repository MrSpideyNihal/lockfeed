import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:lockfeed/app/native.dart';
import 'package:lockfeed/app/theme.dart';
import 'package:lockfeed/ui/app_picker.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('lockfeed/native');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final apps = <Map<String, String>>[];

  setUp(() {
    apps
      ..clear()
      ..add({'package': 'com.example.first', 'label': 'First App'});
    messenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getInstalledApps') return List<Map<String, String>>.of(apps);
      return null;
    });
  });

  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
  });

  testWidgets('picker refreshes cached installed apps so newly installed apps appear', (tester) async {
    // Populate Native._apps cache before the picker opens.
    final initial = await Native.installedApps();
    expect(initial.map((a) => a.package), ['com.example.first']);

    // Simulate a new app installed while LockFeed is open.
    apps.add({'package': 'com.example.second', 'label': 'New App'});

    await tester.pumpWidget(
      MaterialApp(
        theme: kLightTheme,
        home: Scaffold(
          body: AppPickerList(selected: const {}, onChanged: (_) {}),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('First App'), findsOneWidget);
    expect(find.text('New App'), findsOneWidget);
  });

  group('free limit', () {
    Set<String>? changed;
    var limitHit = false;

    Future<void> pumpPicker(WidgetTester tester, Set<String> selected) async {
      changed = null;
      limitHit = false;
      await tester.pumpWidget(
        MaterialApp(
          theme: kLightTheme,
          home: Scaffold(
            body: AppPickerList(
              selected: selected,
              limit: 3,
              onLimit: () => limitHit = true,
              onChanged: (s) => changed = s,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();
    }

    setUp(() {
      apps
        ..clear()
        ..addAll([
          {'package': 'com.example.a', 'label': 'App A'},
          {'package': 'com.example.b', 'label': 'App B'},
          {'package': 'com.example.c', 'label': 'App C'},
          {'package': 'com.example.d', 'label': 'App D'},
        ]);
    });

    testWidgets('an uninstalled locked app does not use up a slot', (tester) async {
      // com.example.gone was locked, then uninstalled: the picker can't list it, so it can't be unticked.
      await pumpPicker(tester, {'com.example.gone', 'com.example.a', 'com.example.b'});

      await tester.tap(find.text('App C'));
      await tester.pump();

      expect(limitHit, isFalse);
      // It stays in the set, so it is locked again if the app is reinstalled.
      expect(changed, {'com.example.gone', 'com.example.a', 'com.example.b', 'com.example.c'});
    });

    testWidgets('installed apps still count towards the limit', (tester) async {
      await pumpPicker(tester, {'com.example.a', 'com.example.b', 'com.example.c'});

      await tester.tap(find.text('App D'));
      await tester.pump();

      expect(limitHit, isTrue);
      expect(changed, isNull);
    });
  });
}
