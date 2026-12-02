import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:lockfeed/app/scope.dart';
import 'package:lockfeed/app/theme.dart';
import 'package:lockfeed/data/bank.dart';
import 'package:lockfeed/data/store.dart';
import 'package:lockfeed/ui/onboarding.dart';
import 'package:lockfeed/ui/phone_setup.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('lockfeed/native');
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final perms = {'usage': false, 'overlay': false};

  setUp(() {
    perms['usage'] = false;
    perms['overlay'] = false;
    messenger.setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'lockPermissions':
          return Map.of(perms);
        case 'isAccessibilityEnabled':
          return false;
        case 'oemInfo':
          return const <String, dynamic>{};
        case 'getInstalledApps':
          return const [];
        case 'getLockedApps':
          return const [];
        default:
          return null;
      }
    });

    // Building the onboarding pages touches Billing.instance, which tries to open a Play Billing
    // connection. Answer that one pigeon call with a valid "ok" result so the future settles.
    // The bytes match in_app_purchase_android 0.5.5's private pigeon codec (see pubspec.lock):
    // a reply list holding PlatformBillingResult(responseCode: ok, debugMessage: '', subResponseCode: 0).
    // If a plugin update changes that format this mock stops decoding - check the codec in the
    // plugin's messages.g.dart and update the bytes to match. A proper test hook in Billing is a follow-up.
    final reply = WriteBuffer()
      ..putUint8(12) // reply list
      ..putUint8(1)
      ..putUint8(139) // PlatformBillingResult
      ..putUint8(12)
      ..putUint8(3)
      ..putUint8(129) // PlatformBillingResponse enum
      ..putUint8(4) // int64
      ..putInt64(3) // ok
      ..putUint8(7) // debugMessage: empty string
      ..putUint8(0)
      ..putUint8(4)
      ..putInt64(0); // subResponseCode
    messenger.setMockMessageHandler(
      'dev.flutter.pigeon.in_app_purchase_android.InAppPurchaseApi.startConnection',
      (message) async => reply.done(),
    );
  });

  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
    messenger.setMockMessageHandler(
      'dev.flutter.pigeon.in_app_purchase_android.InAppPurchaseApi.startConnection',
      null,
    );
  });

  // Page turns run on the ticker; several short pumps carry them further than one long one.
  Future<void> pumpFrames(WidgetTester tester) async {
    for (var i = 0; i < 8; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  Future<void> pumpPermissionPage(WidgetTester tester) async {
    SharedPreferences.setMockInitialValues({});
    final store = await Store.load();
    // compute() inside load() is a real isolate, which fake async never finishes.
    final bank = await tester.runAsync(() => QuestionBank.load()) as QuestionBank;
    await tester.pumpWidget(
      MaterialApp(theme: kLightTheme, home: AppScope(store: store, bank: bank, child: const Onboarding())),
    );
    await pumpFrames(tester);
    await tester.tap(find.text('Get started'));
    await pumpFrames(tester);
    // Nothing is installed or locked in this fake, so the apps page offers to skip.
    await tester.tap(find.text('Skip for now'));
    await pumpFrames(tester);
    expect(find.text('Two quick switches'), findsOneWidget);
  }

  SetupStep step(WidgetTester tester, String title) =>
      tester.widget<SetupStep>(find.byWidgetPredicate((w) => w is SetupStep && w.title == title));

  // Returning from Android Settings resumes the app, which re-reads the permissions.
  Future<void> leaveAndReturn(WidgetTester tester) async {
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pump();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await pumpFrames(tester);
  }

  testWidgets('usage access stays locked until display over other apps is granted', (tester) async {
    // A tall surface, so the permission page's ListView inflates both steps at once.
    tester.view.physicalSize = const Size(900, 2200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    await pumpPermissionPage(tester);

    // Neither switch on: step 2 has no Open button and points back to step 1.
    expect(step(tester, 'Display over other apps').button, 'Open');
    expect(step(tester, 'Usage access').button, isNull);
    expect(find.text('Do step 1 first.'), findsOneWidget);

    // Overlay granted: step 2 offers its Open button, still not done.
    perms['overlay'] = true;
    await leaveAndReturn(tester);
    expect(step(tester, 'Usage access').button, 'Open');
    expect(step(tester, 'Usage access').done, isFalse);
    expect(find.text('Do step 1 first.'), findsNothing);

    // Both granted: both steps done, no Open buttons left.
    perms['usage'] = true;
    await leaveAndReturn(tester);
    expect(step(tester, 'Display over other apps').done, isTrue);
    expect(step(tester, 'Usage access').done, isTrue);
    expect(step(tester, 'Usage access').button, isNull);
  });
}
