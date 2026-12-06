import 'package:flutter/material.dart';

import '../app/growth.dart';
import '../app/native.dart';
import '../app/scope.dart';
import '../app/theme.dart';
import '../data/store.dart';
import '../pro/billing.dart';
import '../pro/lifecycle.dart';
import '../pro/paywall.dart';
import '../pro/pro.dart';
import '../pro/pro_status.dart';
import 'brain.dart';
import 'challenge.dart';
import 'daily.dart';
import 'interests_screen.dart';
import 'exam.dart';
import 'kids_and_language.dart';
import 'detox.dart';
import 'ultra_lock.dart';
import 'apps_screen.dart';
import 'onboarding.dart';
import 'phone_setup.dart';
import 'practice.dart';
import 'settings_screen.dart';
import 'share_card.dart';
import 'stats_screen.dart';
import 'parent_pin.dart';
import 'widgets.dart';

class HomeShell extends StatefulWidget {
  const HomeShell({super.key});

  @override
  State<HomeShell> createState() => _HomeShellState();
}

class _HomeShellState extends State<HomeShell> with WidgetsBindingObserver {
  int _tab = 0;
  final _status = ProtectionStatus();

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _status.store = context.store;
    _status.refresh();
    ProLifecycle.restored.addListener(_onRestored);
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      await _checkProEnded();
      // Pro-ended recap comes first; update / what's new / review wait their turn.
      if (mounted && !context.store.proEndedPending) {
        Growth.afterHomeOpens(context, context.store);
      }
    });
  }

  void _onRestored() {
    final n = ProLifecycle.restored.value;
    if (n == 0 || !mounted) return;
    ProLifecycle.restored.value = 0;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          'Welcome back to Pro. $n app${n == 1 ? ' is' : 's are'} locked again.',
        ),
      ),
    );
  }

  /// Once, after Pro ends: what changed and how to get it back.
  Future<void> _checkProEnded() async {
    if (!mounted) return;
    final store = context.store;
    await store.reload();
    await _endTrialIfOver(store);
    if (mounted && store.proEndedPending && !store.pro) {
      showProEnded(context, store);
    }
  }

  /// After Pro ended and the grace days are over: keep the most-used apps, pause the rest. Once.
  Future<void> _endTrialIfOver(Store store) async {
    await ProLifecycle.applyGraceIfDue(store);
    await ProLifecycle.fillFreeSlots(store);
    // Kids mode set up before Pro started: its apps must be locked for the question to appear.
    if (store.hasPro && store.kidApps.isNotEmpty) {
      final locked = await Native.lockedApps();
      if (!locked.containsAll(store.kidApps)) await Native.setLockedApps({...locked, ...store.kidApps});
    }
  }

  @override
  void dispose() {
    ProLifecycle.restored.removeListener(_onRestored);
    WidgetsBinding.instance.removeObserver(this);
    _status.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // With a parent PIN, leaving the app on the Settings tab must not leave Settings open for the child.
    if (state == AppLifecycleState.paused && _tab == 3 && context.store.hasPin) setState(() => _tab = 0);
    if (state == AppLifecycleState.resumed) {
      // The gate isolate may have recorded answers while we were in the background.
      _status.refresh();
      // Re-check the subscription so an expired Pro is noticed quickly.
      Billing.instance.refreshEntitlement();
      final store = context.store;
      store.claimDetoxReward().then((won) {
        if (won && mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text('Detox complete! Your Scroll IQ went up.'),
            ),
          );
        }
      });
      store.reload().then((_) async {
        await _endTrialIfOver(store);
        if (!mounted) return;
        if (store.proEndedPending && !store.pro) {
          showProEnded(context, store);
        } else if (store.coffeeDue) {
          showProNudge(context, store);
        }
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final pages = [
      HomeTab(status: _status, onOpenStats: () {
        StatsScreen.reload.value++;
        setState(() => _tab = 2);
      }),
      const PracticeHub(),
      const StatsScreen(),
      SettingsScreen(status: _status),
    ];
    return Scaffold(
      body: IndexedStack(index: _tab, children: pages),
      bottomNavigationBar: NavigationBar(
        selectedIndex: _tab,
        onDestinationSelected: (i) async {
          // Settings can turn the lock off, so it asks for the parent PIN when one is set.
          if (i == 3 && !await askPin(context, reason: 'Settings need the parent PIN')) return;
          if (i == 2) StatsScreen.reload.value++;
          if (mounted) setState(() => _tab = i);
        },
        backgroundColor: context.lf.card,
        surfaceTintColor: Colors.transparent,
        indicatorColor: context.lf.accentSoft,
        height: 68,
        labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
        destinations: const [
          NavigationDestination(
            icon: Icon(Icons.home_outlined),
            selectedIcon: Icon(Icons.home_rounded),
            label: 'Home',
          ),
          NavigationDestination(
            icon: Icon(Icons.school_outlined),
            selectedIcon: Icon(Icons.school_rounded),
            label: 'Practice',
          ),
          NavigationDestination(
            icon: Icon(Icons.bar_chart_outlined),
            selectedIcon: Icon(Icons.bar_chart_rounded),
            label: 'Stats',
          ),
          NavigationDestination(
            icon: Icon(Icons.settings_outlined),
            selectedIcon: Icon(Icons.settings_rounded),
            label: 'Settings',
          ),
        ],
      ),
    );
  }
}

/// Live state of the lock: accessibility permission, master switch and locked apps.
class ProtectionStatus extends ChangeNotifier {
  bool accessibility = true;

  /// Switched on but not running: the phone stopped the service (common on Xiaomi/Redmi).
  bool stopped = false;

  /// Android has LockFeed in "Restricted" battery mode: the lock can't restart in the background.
  bool restricted = false;

  /// When LockFeed was last opened and found the lock not running, or null. The cause is unknown: the phone's
  /// battery saver and a force stop by the user look the same from here.
  DateTime? wasOffAt;

  /// Show the "the lock was off" warning (or the Restricted battery one).
  bool get pausedWarning =>
      restricted || (wasOffAt != null && DateTime.now().difference(wasOffAt!) < const Duration(days: 3));

  /// The user opened the fix: forget the "was off" event (Restricted keeps showing until it's fixed).
  Future<void> dismissWasOff() async {
    wasOffAt = null;
    await Native.clearLockWasOff();
    notifyListeners();
  }

  /// Notifications are off, so LockFeed can't warn when the phone stops the lock.
  bool notificationsOff = false;
  LockConfig config = const LockConfig();
  Set<String> locked = {};
  bool loaded = false;

  /// An installed browser that isn't locked while Instagram/YouTube are (they also open in a browser).
  (String, String)? browserTip;

  static const _browsers = [
    ('com.android.chrome', 'Chrome'),
    ('com.sec.android.app.sbrowser', 'Samsung Internet'),
    ('com.mi.globalbrowser', 'Mi Browser'),
    ('com.brave.browser', 'Brave'),
    ('org.mozilla.firefox', 'Firefox'),
    ('com.microsoft.emmx', 'Edge'),
    ('com.opera.browser', 'Opera'),
  ];

  Future<void> _findBrowserTip() async {
    browserTip = null;
    const social = {'com.instagram.android', 'com.google.android.youtube', 'com.facebook.katana'};
    if (!locked.any(social.contains)) return;
    final installed = (await Native.installedApps()).map((a) => a.package).toSet();
    for (final b in _browsers) {
      if (installed.contains(b.$1) && !locked.contains(b.$1)) {
        browserTip = b;
        return;
      }
    }
  }

  /// The old Accessibility switch (now only the optional exact Reels counter) is on.
  bool exactCounter = false;

  Future<void> refresh() async {
    final r = await Future.wait([
      Native.isAccessibilityEnabled(),
      Native.config(),
      Native.lockedApps(),
    ]);
    accessibility = r[0] as bool;
    config = r[1] as LockConfig;
    locked = r[2] as Set<String>;
    exactCounter = await Native.exactCounterEnabled();
    notificationsOff = Native.demoApps == null && !await Native.notificationsAllowed();
    if (Native.demoApps == null) {
      final oem = await Native.oemInfo();
      restricted = oem['restricted'] == true;
      final off = (oem['lockWasOffAt'] as num?)?.toInt() ?? 0;
      wasOffAt = off > 0 ? DateTime.fromMillisecondsSinceEpoch(off) : null;
    }
    await _findBrowserTip();
    loaded = true;
    notifyListeners();
    // "Switched on but not running" is checked in the background so it never delays the screen
    // (or a settings toggle).
    final alive = !accessibility || await Native.serviceAlive();
    if (alive) {
      if (stopped) {
        stopped = false;
        notifyListeners();
      }
      return;
    }
    // Android may need a moment to reconnect the service after the app starts.
    await Future<void>.delayed(const Duration(milliseconds: 1800));
    final nowStopped =
        !await Native.serviceAlive() && await Native.isAccessibilityEnabled();
    if (nowStopped != stopped) {
      stopped = nowStopped;
      notifyListeners();
    }
  }

  /// Set when the app wires up a store: apps the user unlocks must not be re-locked behind their back.
  Store? store;

  Future<void> setLocked(Set<String> apps) async {
    final removed = locked.difference(apps);
    locked = apps;
    notifyListeners();
    await Native.setLockedApps(apps);
    final s = store;
    if (s != null && removed.isNotEmpty) {
      // A kid game the parent stopped locking leaves Kids mode too (else it is re-locked on the next open).
      if (s.kidApps.any(removed.contains)) await s.setKidApps(s.kidApps.difference(removed));
    }
  }

  Future<void> update({
    bool? enabled,
    int? unlockMinutes,
    bool? scheduleEnabled,
    int? scheduleStart,
    int? scheduleEnd,
    bool? dailySummary,
    int? nudges,
    bool? strict,
    int? detoxUntil,
    bool? relockOnLeave,
    bool? detoxAll,
    bool? reelsOn,
    bool? islandOn,
    Map<String, int>? limits,
    int? buddyTone,
    bool? detoxHard,
  }) async {
    await Native.setConfig(
      limits: limits,
      buddyTone: buddyTone,
      detoxHard: detoxHard,
      relockOnLeave: relockOnLeave,
      detoxAll: detoxAll,
      reelsOn: reelsOn,
      islandOn: islandOn,
      dailySummary: dailySummary,
      nudges: nudges,
      strict: strict,
      detoxUntil: detoxUntil,
      enabled: enabled,
      unlockMinutes: unlockMinutes,
      scheduleEnabled: scheduleEnabled,
      scheduleStart: scheduleStart,
      scheduleEnd: scheduleEnd,
    );
    await refresh();
  }
}

class HomeTab extends StatelessWidget {
  const HomeTab({super.key, required this.status, required this.onOpenStats});
  final ProtectionStatus status;
  final VoidCallback onOpenStats;

  String _greeting() {
    final h = DateTime.now().hour;
    if (h < 5) return 'Up late';
    if (h < 12) return 'Good morning';
    if (h < 17) return 'Good afternoon';
    return 'Good evening';
  }

  @override
  Widget build(BuildContext context) {
    final store = context.store;
    return ListenableBuilder(
      listenable: Listenable.merge([store, status]),
      builder: (context, _) {
        final lf = context.lf;
        final name = store.name.isEmpty ? '' : ', ${store.name}';
        return SafeArea(
          bottom: false,
          child: ListView(
            padding: const EdgeInsets.fromLTRB(20, 8, 20, 24),
            children: [
              Row(
                children: [
                  const LogoMark(size: 34),
                  const SizedBox(width: 8),
                  // Takes all the free space, and only shortens on a very narrow screen.
                  Expanded(
                    child: Text(
                      'LockFeed',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: context.tt.headlineSmall?.copyWith(
                        fontWeight: FontWeight.w800,
                      ),
                    ),
                  ),
                  if (store.pro)
                    const ProBadge()
                  else
                    _ProButton(onTap: () => openPro(context)),
                  const SizedBox(width: 4),
                  _MasterSwitch(status: status),
                ],
              ),
              const SizedBox(height: 14),
              if (status.loaded && !status.accessibility) ...[
                Panel(
                  onTap: () => showA11yGuide(context),
                  color: lf.dangerSoft,
                  borderColor: lf.danger.withValues(alpha: 0.35),
                  child: Row(
                    children: [
                      Icon(Icons.warning_amber_rounded, color: lf.danger),
                      const SizedBox(width: 12),
                      const Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Protection is off',
                              style: TextStyle(fontWeight: FontWeight.w700),
                            ),
                            SizedBox(height: 2),
                            Text(
                              'Turn on two quick switches so locked apps ask a question.',
                              style: TextStyle(fontSize: 13, height: 1.3),
                            ),
                          ],
                        ),
                      ),
                      Icon(Icons.chevron_right_rounded, color: lf.muted),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
              ],
              if (status.loaded && status.accessibility && status.pausedWarning && !status.stopped) ...[
                Panel(
                  onTap: () async {
                    await status.dismissWasOff();
                    if (context.mounted) await showPhoneSetup(context);
                    await status.refresh();
                  },
                  color: lf.dangerSoft,
                  borderColor: lf.danger.withValues(alpha: 0.35),
                  child: Row(
                    children: [
                      Icon(Icons.battery_alert_rounded, color: lf.danger),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              // Restricted is a cause we can see. A lock found off could be the phone or a force
                              // stop, so that one doesn't blame the phone.
                              status.restricted ? 'Your phone paused the lock' : 'The lock was off',
                              style: const TextStyle(fontWeight: FontWeight.w700),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              status.restricted
                                  ? 'LockFeed’s battery is set to Restricted, so the lock stops in the background and '
                                      'only comes back when you open LockFeed. Tap to set it to Unrestricted.'
                                  : 'The lock wasn’t running until you opened LockFeed just now, so locked apps opened '
                                      'without a quiz. Battery saving or a force stop can do this. Tap to see how to '
                                      'keep the lock running.',
                              style: const TextStyle(fontSize: 13, height: 1.3),
                            ),
                          ],
                        ),
                      ),
                      Icon(Icons.chevron_right_rounded, color: lf.muted),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
              ],
              if (status.loaded && status.accessibility && status.notificationsOff && !status.stopped) ...[
                Panel(
                  onTap: Native.openNotificationSettings,
                  color: lf.accentSoft,
                  borderColor: Colors.transparent,
                  child: Row(
                    children: [
                      Icon(Icons.notifications_off_outlined, color: lf.text),
                      const SizedBox(width: 12),
                      const Expanded(
                        child: Text(
                          'Turn on notifications, so LockFeed can tell you if your phone ever stops the lock.',
                          style: TextStyle(fontSize: 13, height: 1.3),
                        ),
                      ),
                      Icon(Icons.chevron_right_rounded, color: lf.muted),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
              ],
              if (status.loaded && status.accessibility && status.stopped) ...[
                Panel(
                  onTap: () => showLockStopped(context),
                  color: lf.dangerSoft,
                  borderColor: lf.danger.withValues(alpha: 0.35),
                  child: Row(
                    children: [
                      Icon(Icons.warning_amber_rounded, color: lf.danger),
                      const SizedBox(width: 12),
                      const Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Your phone stopped the lock',
                              style: TextStyle(fontWeight: FontWeight.w700),
                            ),
                            SizedBox(height: 2),
                            Text(
                              'The switches are on, but the lock isn’t running. Tap to fix it in 1 minute.',
                              style: TextStyle(fontSize: 13, height: 1.3),
                            ),
                          ],
                        ),
                      ),
                      Icon(Icons.chevron_right_rounded, color: lf.muted),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
              ],
              Padding(
                padding: const EdgeInsets.only(left: 2, bottom: 10),
                child: Text(
                  '${_greeting()}$name',
                  style: TextStyle(
                    fontFamily: kHand,
                    fontSize: 30,
                    color: lf.text,
                  ),
                ),
              ),
              TodayCard(
                store: store,
                reelsOn: status.config.reelsOn,
                onTap: onOpenStats,
                onTurnOnReels: () => status.update(reelsOn: true),
              ),
              if (store.exam != null && (store.examDaysLeft ?? -1) >= 0) ...[
                const SizedBox(height: 12),
                const ExamCard(),
              ],
              if (store.trialDay != null) ...[
                const SizedBox(height: 12),
                _TrialCard(store: store),
              ],
              if (status.config.inDetox) ...[
                const SizedBox(height: 12),
                DetoxBanner(
                  config: status.config,
                  onTap: () => status.config.inUltraLock ? openUltraLock(context, status) : openDetox(context, status),
                ),
              ],
              SectionTitle(
                'Locked apps',
                action: 'Manage',
                onAction: () => _openApps(context),
              ),
              _LockedRow(status: status, onManage: () => _openApps(context)),
              const SizedBox(height: 14),
              IntrinsicHeight(
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Expanded(
                      child: _HomeTile(
                        icon: Icons.spa_rounded,
                        title: 'Focus Detox',
                        subtitle: status.config.inUltraLock
                            ? 'Ultra lock on'
                            : status.config.inDetox
                                ? 'On now'
                                : 'Detox or Ultra lock',
                        pro: !store.hasPro,
                        onTap: () => status.config.inUltraLock ? openUltraLock(context, status) : openDetox(context, status),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: _HomeTile(
                        icon: Icons.tune_rounded,
                        title: 'Your topics',
                        subtitle: '${store.allowedInterests.length} on · Edit',
                        onTap: () => Navigator.push(
                          context,
                          MaterialPageRoute(
                            builder: (_) => const InterestsScreen(),
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 10),
              IntrinsicHeight(
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Expanded(child: _KidsTile(store: store, status: status)),
                    const SizedBox(width: 10),
                    Expanded(
                      child: _HomeTile(
                        icon: Icons.event_rounded,
                        title: 'Exam countdown',
                        subtitle: switch (store.examDaysLeft) {
                          null => 'Set your exam date',
                          final d when d < 0 => 'Exam done. Set a new date',
                          0 => 'Today. All the best!',
                          1 => '1 day left',
                          final d => '$d days left · ${store.today.correct}/${store.examTarget} today',
                        },
                        onTap: () => openExamSetup(context),
                      ),
                    ),
                  ],
                ),
              ),
              // One slim row for the daily habit: play it, then share the result.
              const SizedBox(height: 10),
              const DailyCard(),
              if (DateTime.now().weekday == DateTime.sunday) ...[
                const SizedBox(height: 10),
                Panel(
                  flat: true,
                  onTap: () => openWeekShare(context),
                  child: Row(
                    children: [
                      Icon(Icons.ios_share_rounded, color: lf.text),
                      const SizedBox(width: 12),
                      const Expanded(
                        child: Text(
                          'Your week is ready. Share it.',
                          style: TextStyle(fontWeight: FontWeight.w600),
                        ),
                      ),
                      Icon(Icons.chevron_right_rounded, color: lf.muted),
                    ],
                  ),
                ),
              ],
              Center(
                child: TextButton.icon(
                  onPressed: () => openPreview(
                    context,
                    const AppInfo('com.instagram.android', 'Instagram'),
                  ),
                  icon: const Icon(Icons.play_circle_outline_rounded, size: 20),
                  label: const Text('See the quiz in action'),
                ),
              ),
              if (status.browserTip != null && !store.browserTipDone) ...[
                const SizedBox(height: 10),
                _BrowserTip(status: status, store: store),
              ],
              if (store.inGrace && status.locked.length > kFreeAppLimit) ...[
                const SizedBox(height: 10),
                Panel(
                  onTap: () => _openApps(context),
                  color: lf.accentSoft,
                  padding: const EdgeInsets.fromLTRB(16, 12, 12, 12),
                  child: Row(
                    children: [
                      Icon(Icons.lock_clock_rounded, color: lf.text),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text('Choose $kFreeAppLimit apps to keep locked',
                                style: const TextStyle(fontWeight: FontWeight.w700)),
                            Text(
                              'Pro has ended. Your locks still work for ${store.graceDaysLeft} more day${store.graceDaysLeft == 1 ? '' : 's'}; '
                              'after that we keep your $kFreeAppLimit most-used.',
                              style: TextStyle(color: lf.muted, fontSize: 12.5, height: 1.3),
                            ),
                          ],
                        ),
                      ),
                      Icon(Icons.chevron_right_rounded, color: lf.muted),
                    ],
                  ),
                ),
              ],
              if (store.pausedApps.isNotEmpty && !store.hasPro) ...[
                const SizedBox(height: 8),
                Panel(
                  flat: true,
                  onTap: () =>
                      openPro(context, reason: 'Turn your paused apps back on'),
                  padding: const EdgeInsets.symmetric(
                    horizontal: 14,
                    vertical: 10,
                  ),
                  child: Row(
                    children: [
                      const ProBadge(small: true),
                      const SizedBox(width: 10),
                      Expanded(
                        child: Text(
                          '${store.pausedApps.length} more app${store.pausedApps.length == 1 ? ' is' : 's are'} paused. Pro turns them back on.',
                          style: const TextStyle(
                            fontSize: 13,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ],
          ),
        );
      },
    );
  }

  void _openApps(BuildContext context) => Navigator.push(
    context,
    MaterialPageRoute(builder: (_) => AppsScreen(status: status)),
  );
}

/// Instagram and YouTube also open in a browser: offer to lock it too, once.
class _BrowserTip extends StatelessWidget {
  const _BrowserTip({required this.status, required this.store});
  final ProtectionStatus status;
  final Store store;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    final (pkg, name) = status.browserTip!;
    return Panel(
      padding: const EdgeInsets.fromLTRB(16, 12, 8, 6),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(Icons.public_rounded, color: lf.text),
              const SizedBox(width: 10),
              Expanded(
                child: Text('Instagram and YouTube also open in $name. Lock $name too?',
                    style: const TextStyle(fontWeight: FontWeight.w600, height: 1.3)),
              ),
            ],
          ),
          Row(
            mainAxisAlignment: MainAxisAlignment.end,
            children: [
              TextButton(onPressed: store.setBrowserTipDone, child: Text('No thanks', style: TextStyle(color: lf.muted))),
              TextButton(
                onPressed: () async {
                  if (!store.hasPro && status.locked.length >= kFreeAppLimit) {
                    openPro(context, reason: 'Free plan locks $kFreeAppLimit apps');
                    return;
                  }
                  await Native.setLockedApps({...status.locked, pkg});
                  await store.setBrowserTipDone();
                  await status.refresh();
                },
                child: Text('Lock $name'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

/// Kids mode on Home: how the child did today once it's on, the way in to set it up before that.
class _KidsTile extends StatelessWidget {
  const _KidsTile({required this.store, required this.status});
  final Store store;
  final ProtectionStatus status;

  @override
  Widget build(BuildContext context) {
    final on = store.hasPro && store.kidApps.isNotEmpty;
    final name = store.kidName.isEmpty ? 'Kids' : store.kidName;
    final (tried, right) = store.kidToday;
    return _HomeTile(
      icon: Icons.child_care_rounded,
      title: on ? '$name today' : 'Kids mode',
      subtitle: !on
          ? (store.kidApps.isNotEmpty ? 'Set up for ${store.kidName.isEmpty ? 'your child' : store.kidName}. Starts with Pro' : 'Set up for your child in 2 min')
          : tried == 0
              ? 'No questions yet today'
              : '$right of $tried right',
      pro: !store.hasPro,
      onTap: () => openKidsMode(context, status),
    );
  }
}

/// A small Home shortcut: icon, title, one line.
class _HomeTile extends StatelessWidget {
  const _HomeTile({
    required this.icon,
    required this.title,
    required this.subtitle,
    required this.onTap,
    this.pro = false,
  });
  final IconData icon;
  final String title;
  final String subtitle;
  final VoidCallback onTap;
  final bool pro;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    return Panel(
      onTap: onTap,
      padding: const EdgeInsets.all(14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(icon, color: lf.text),
              const Spacer(),
              if (pro) const ProBadge(small: true),
            ],
          ),
          const SizedBox(height: 8),
          Text(title, style: const TextStyle(fontWeight: FontWeight.w700)),
          Text(
            subtitle,
            style: TextStyle(color: lf.muted, fontSize: 12.5, height: 1.3),
          ),
        ],
      ),
    );
  }
}

/// During Google Play's free month: days left, and a plain reminder that it renews automatically.
class _TrialCard extends StatelessWidget {
  const _TrialCard({required this.store});
  final Store store;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    final left = (kTrialDays - (store.trialDay ?? kTrialDays) + 1).clamp(0, kTrialDays);
    final soon = left <= 3;
    return Panel(
      onTap: openManageSubscription,
      color: soon ? lf.accentSoft : null,
      padding: const EdgeInsets.fromLTRB(16, 12, 12, 12),
      child: Row(
        children: [
          const ProBadge(small: true),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  left <= 1 ? 'Your free month ends today' : 'Free month · $left days left',
                  style: const TextStyle(fontWeight: FontWeight.w700),
                ),
                Text(
                  !store.proRenews
                      ? 'You cancelled, so it won’t renew. Pro stops when the month ends.'
                      : store.trialChargeDate != null
                          ? '${Billing.instance.regularPrice} will be charged on ${fmtDay(store.trialChargeDate!)} unless you cancel in Google Play.'
                          : 'Then ${Billing.instance.regularPrice}/month, renewing automatically. Cancel anytime in Google Play.',
                  style: TextStyle(color: lf.muted, fontSize: 12.5, height: 1.3),
                ),
              ],
            ),
          ),
          Icon(Icons.chevron_right_rounded, color: lf.muted),
        ],
      ),
    );
  }
}

class _MasterSwitch extends StatelessWidget {
  const _MasterSwitch({required this.status});
  final ProtectionStatus status;

  @override
  Widget build(BuildContext context) {
    final on = status.config.enabled;
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(
          on ? 'On' : 'Paused',
          style: TextStyle(
            fontWeight: FontWeight.w600,
            color: on ? context.lf.success : context.lf.muted,
          ),
        ),
        const SizedBox(width: 6),
        Switch(
          value: on,
          onChanged: (v) async {
            if (!v && !await askPin(context, reason: 'Pausing LockFeed needs the parent PIN', always: true)) return;
            if (!context.mounted) return;
            if (!v && status.config.inDetox) {
              ScaffoldMessenger.of(context).showSnackBar(
                const SnackBar(
                  content: Text(
                    'Detox or Ultra lock is on. LockFeed can’t be paused until it ends.',
                  ),
                ),
              );
              return;
            }
            if (!v && status.config.strict) {
              final ok = await runChallenge(
                context,
                title: 'Ultra-strict: pause LockFeed',
              );
              if (ok) status.update(enabled: false);
              return;
            }
            if (!v) {
              final ok = await showDialog<bool>(
                context: context,
                builder: (c) => AlertDialog(
                  title: const Text('Pause LockFeed?'),
                  content: const Text(
                    'Locked apps will open without a quiz until you turn it back on.',
                  ),
                  actions: [
                    TextButton(
                      onPressed: () => Navigator.pop(c, false),
                      child: const Text('Keep on'),
                    ),
                    TextButton(
                      onPressed: () => Navigator.pop(c, true),
                      child: const Text('Pause'),
                    ),
                  ],
                ),
              );
              if (ok != true) return;
            }
            status.update(enabled: v);
          },
        ),
      ],
    );
  }
}

class _LockedRow extends StatelessWidget {
  const _LockedRow({required this.status, required this.onManage});
  final ProtectionStatus status;
  final VoidCallback onManage;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    return FutureBuilder<List<AppInfo>>(
      future: Native.installedApps(),
      builder: (context, snap) {
        final all = snap.data ?? const <AppInfo>[];
        final apps = all
            .where((a) => status.locked.contains(a.package))
            .toList();
        return Panel(
          padding: const EdgeInsets.symmetric(vertical: 14, horizontal: 8),
          child: apps.isEmpty
              ? InkWell(
                  onTap: onManage,
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 8,
                      vertical: 6,
                    ),
                    child: Row(
                      children: [
                        Icon(
                          Icons.add_circle_outline_rounded,
                          color: context.cs.primary,
                        ),
                        const SizedBox(width: 10),
                        const Expanded(
                          child: Text(
                            'Choose apps to lock',
                            style: TextStyle(fontWeight: FontWeight.w600),
                          ),
                        ),
                      ],
                    ),
                  ),
                )
              : SizedBox(
                  height: 78,
                  child: ListView(
                    scrollDirection: Axis.horizontal,
                    children: [
                      for (final a in apps) _lockedApp(context, a),
                      SizedBox(
                        width: 72,
                        child: Column(
                          children: [
                            InkWell(
                              borderRadius: BorderRadius.circular(14),
                              onTap: onManage,
                              child: Container(
                                width: 46,
                                height: 46,
                                decoration: BoxDecoration(
                                  borderRadius: BorderRadius.circular(14),
                                  border: Border.all(color: lf.border),
                                ),
                                child: Icon(Icons.add_rounded, color: lf.muted),
                              ),
                            ),
                            const SizedBox(height: 6),
                            Text(
                              'More',
                              style: TextStyle(fontSize: 11.5, color: lf.muted),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
        );
      },
    );
  }

  Widget _lockedApp(BuildContext context, AppInfo a) {
    return SizedBox(
      width: 72,
      child: InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: () => _appSheet(context, a),
        child: Column(
          children: [
            AppIcon(a.package, size: 46, label: a.label),
            const SizedBox(height: 6),
            Text(
              a.label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 11.5),
            ),
          ],
        ),
      ),
    );
  }

  void _appSheet(BuildContext context, AppInfo a) {
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      builder: (sheet) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(20, 0, 20, 12),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              AppIcon(a.package, size: 56, label: a.label),
              const SizedBox(height: 8),
              Text(a.label, style: context.tt.titleLarge),
              const SizedBox(height: 16),
              ListTile(
                leading: const Icon(Icons.visibility_outlined),
                title: const Text('Preview the quiz'),
                subtitle: const Text('See the gate without unlocking'),
                onTap: () {
                  Navigator.pop(sheet);
                  openPreview(context, a);
                },
              ),
              ListTile(
                leading: const Icon(Icons.open_in_new_rounded),
                title: Text('Open ${a.label} to test'),
                subtitle: Text(
                  status.accessibility
                      ? 'The real lock should appear'
                      : 'Turn on protection first',
                ),
                onTap: () {
                  Navigator.pop(sheet);
                  if (!status.accessibility) {
                    showA11yGuide(context);
                  } else {
                    Native.launchApp(a.package);
                  }
                },
              ),
              ListTile(
                leading: Icon(
                  Icons.lock_open_rounded,
                  color: context.lf.danger,
                ),
                title: Text(
                  'Stop locking ${a.label}',
                  style: TextStyle(color: context.lf.danger),
                ),
                onTap: () async {
                  Navigator.pop(sheet);
                  if (!await askPin(context, reason: 'Unlocking an app needs the parent PIN', always: true)) return;
                  status.setLocked(Set.of(status.locked)..remove(a.package));
                },
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _ProButton extends StatelessWidget {
  const _ProButton({required this.onTap});
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => Material(
    color: kYellow,
    shape: StadiumBorder(side: BorderSide(color: context.lf.ink, width: 1.6)),
    child: InkWell(
      customBorder: const StadiumBorder(),
      onTap: onTap,
      child: const Padding(
        padding: EdgeInsets.symmetric(horizontal: 10, vertical: 6),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.card_giftcard_rounded, size: 16, color: kInk),
            SizedBox(width: 4),
            Text(
              'PRO',
              style: TextStyle(
                fontWeight: FontWeight.w800,
                color: kInk,
                fontSize: 12.5,
                letterSpacing: 0.5,
              ),
            ),
          ],
        ),
      ),
    ),
  );
}
