import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../app/growth.dart';
import '../app/native.dart';
import '../app/scope.dart';
import '../app/theme.dart';
import '../pro/billing.dart';
import '../pro/paywall.dart';
import '../pro/pro_status.dart';
import 'apps_screen.dart';
import 'challenge.dart';
import 'detox.dart';
import 'kids_and_language.dart';
import 'limits_screen.dart';
import 'ultra_lock.dart';
import 'phone_setup.dart';
import 'widgets.dart';
import 'custom_questions.dart';
import 'home.dart';
import 'interests_screen.dart';
import 'onboarding.dart';
import 'contributors_screen.dart';
import 'sources_screen.dart';
import 'parent_pin.dart';
import 'support_screen.dart';

const kAppVersion = '2.0.4';
const kSupportEmail = 'lockfeedsupport@gmail.com';
const kPlayStoreUrl ='https://play.google.com/store/apps/details?id=com.lockfeed.myapp';
const kSourceCodeUrl = 'https://github.com/MrSpideyNihal/lockfeed';

class SettingsScreen extends StatelessWidget {
  const SettingsScreen({super.key, required this.status});
  final ProtectionStatus status;

  @override
  Widget build(BuildContext context) {
    final store = context.store;
    return ListenableBuilder(
      listenable: Listenable.merge([store, status]),
      builder: (context, _) {
        final cfg = status.config;
        return SafeArea(
          bottom: false,
          child: ListView(
            padding: const EdgeInsets.fromLTRB(20, 12, 20, 32),
            children: [
              Text('Settings', style: context.tt.headlineMedium),
              _Group('LockFeed Pro', [
                _Tile(
                  icon: Icons.workspace_premium_outlined,
                  iconColor: context.lf.warm,
                  title: store.pro ? 'Pro is active' : 'Get Pro',
                  value: !store.pro
                      ? 'See what’s inside'
                      : store.trialDay != null
                          ? 'Free month · day ${store.trialDay}'
                          : (store.proRenews ? 'Thank you' : 'Ends soon'),
                  onTap: () => openPro(context),
                ),
                if (store.pro)
                  _Tile(
                    icon: Icons.manage_accounts_outlined,
                    title: 'Manage or cancel subscription',
                    onTap: openManageSubscription,
                  ),
                _Tile(
                  icon: Icons.restore_rounded,
                  title: 'Restore purchase',
                  onTap: () async {
                    final messenger = ScaffoldMessenger.of(context);
                    messenger.showSnackBar(const SnackBar(content: Text('Checking Google Play…'), duration: Duration(seconds: 2)));
                    await Billing.instance.restore();
                    // Play answers on a stream; give it a moment before reporting.
                    await Future<void>.delayed(const Duration(milliseconds: 1800));
                    messenger
                      ..hideCurrentSnackBar()
                      ..showSnackBar(SnackBar(content: Text(store.pro ? 'Pro is active on this account.' : 'No active Pro subscription found for this Google account.')));
                  },
                ),
              ]),
              _Group('Your lock', [
                _Tile(
                  icon: status.accessibility ? Icons.verified_user_outlined : Icons.gpp_maybe_outlined,
                  iconColor: status.accessibility ? context.lf.success : context.lf.danger,
                  title: 'Lock permissions',
                  value: status.accessibility ? 'On' : 'Off',
                  onTap: () => status.accessibility ? Native.openUsageAccess() : showA11yGuide(context),
                ),
                _Tile(
                  icon: Icons.lock_outline_rounded,
                  title: 'Locked apps',
                  value: '${status.locked.length}',
                  onTap: () => Navigator.push(context, MaterialPageRoute(builder: (_) => AppsScreen(status: status))),
                ),
                _Tile(
                  icon: Icons.hourglass_bottom_rounded,
                  title: 'Daily time limits',
                  value: cfg.limits.isEmpty ? null : '${cfg.limits.length} app${cfg.limits.length == 1 ? '' : 's'}',
                  badge: !store.hasPro,
                  onTap: () async {
                    if (!requirePro(context, 'Daily time limits are a Pro feature')) return;
                    if (!await askPin(context, reason: 'Changing limits needs the parent PIN', always: true)) return;
                    if (context.mounted) await openLimits(context, status);
                  },
                ),
                _Tile(
                  icon: Icons.category_outlined,
                  title: 'Topics',
                  value: '${store.allowedInterests.length}',
                  onTap: () => Navigator.push(context, MaterialPageRoute(builder: (_) => const InterestsScreen())),
                ),
                _Tile(
                  icon: Icons.tune_rounded,
                  title: 'Difficulty',
                  value: const ['Mixed', 'Easy', 'Medium', 'Hard'][store.difficulty],
                  onTap: () => _choose<int>(
                    context,
                    'Difficulty',
                    const {0: 'Mixed', 1: 'Easy', 2: 'Medium', 3: 'Hard'},
                    store.difficulty,
                    store.setDifficulty,
                  ),
                ),
              ]),
              _Group('Buddy and scroll time', [
                _SwitchTile(
                  icon: Icons.timer_outlined,
                  title: 'Track scroll time',
                  subtitle: 'Minutes in Instagram and YouTube today',
                  value: cfg.reelsOn,
                  onChanged: (v) => status.update(reelsOn: v),
                ),
                _SwitchTile(
                  icon: Icons.view_agenda_outlined,
                  title: 'Show Buddy',
                  subtitle: 'Shows your minutes while you scroll. Drag him anywhere.',
                  value: cfg.islandOn && cfg.reelsOn,
                  // Buddy needs scroll time, so turning him on turns that on too.
                  onChanged: (v) => v ? status.update(islandOn: true, reelsOn: true) : status.update(islandOn: false),
                ),
                if (cfg.reelsOn)
                  _Tile(
                    icon: Icons.record_voice_over_outlined,
                    title: 'Buddy’s voice',
                    value: const ['Kind', 'Roast', 'Off'][cfg.buddyTone.clamp(0, 2)],
                    onTap: () async {
                      // With Kids mode set up, a child shouldn't switch Buddy to roasting.
                      if (store.kidApps.isNotEmpty && !await askPin(context, reason: 'Buddy’s voice needs the parent PIN')) return;
                      if (!context.mounted) return;
                      _choose<int>(
                        context,
                        'Buddy’s voice',
                        const {
                          0: 'Kind: gentle nudges',
                          1: 'Roast: funny, a bit savage',
                          2: 'Off: Buddy stays quiet',
                        },
                        cfg.buddyTone,
                        (v) => status.update(buddyTone: v),
                      );
                    },
                  ),
              ]),
              _Group('Appearance', [
                _Tile(
                  icon: Icons.dark_mode_outlined,
                  title: 'Theme',
                  value: const ['System', 'Light', 'Dark'][store.themeMode.index],
                  onTap: () => _choose<ThemeMode>(
                    context,
                    'Theme',
                    const {ThemeMode.system: 'System default', ThemeMode.light: 'Light', ThemeMode.dark: 'Dark'},
                    store.themeMode,
                    store.setThemeMode,
                  ),
                ),
              ]),
              _MoreSettings(children: [
              _Group('Focus modes', [
                _Tile(
                  icon: Icons.lock_clock_rounded,
                  title: 'Ultra lock',
                  value: cfg.inUltraLock ? 'On' : null,
                  badge: !store.hasPro,
                  onTap: () => openUltraLock(context, status),
                ),
                _SwitchTile(
                  icon: Icons.bedtime_outlined,
                  title: 'Bedtime strict',
                  subtitle: '11 pm to 6 am: no free pass after wrong answers',
                  value: store.bedtimeStrict && store.hasPro,
                  badge: !store.hasPro,
                  onChanged: (v) async {
                    if (!requirePro(context, 'Bedtime strict is a Pro mode')) return;
                    if (!v && !await askPin(context, reason: 'Turning off bedtime strict needs the parent PIN', always: true)) return;
                    await store.setBedtimeStrict(v);
                  },
                ),
                _Tile(
                  icon: Icons.spa_outlined,
                  title: 'Focus Detox',
                  value: cfg.inDetox ? 'On' : null,
                  badge: !store.hasPro,
                  onTap: () => openDetox(context, status),
                ),
                _SwitchTile(
                  icon: Icons.lock_rounded,
                  title: 'Strict mode',
                  subtitle: 'No “Not now” and no opening after wrong answers. Press Home to leave.',
                  value: store.hardLock,
                  onChanged: store.setHardLock,
                ),
                _SwitchTile(
                  icon: Icons.gavel_rounded,
                  title: 'Ultra-strict mode',
                  subtitle: 'No free pass, 2 right in a row, pausing needs a challenge',
                  value: cfg.strict,
                  badge: !store.hasPro,
                  onChanged: (v) async {
                    if (!requirePro(context, 'Ultra-strict is a Pro mode')) return;
                    if (!v) {
                      final ok = await runChallenge(context, title: 'Turn off Ultra-strict');
                      if (!ok) return;
                    }
                    await status.update(strict: v);
                  },
                ),
              ]),
              _Group('Family', [
                _Tile(
                  icon: Icons.shield_outlined,
                  title: 'Parent PIN',
                  value: store.hasPin ? 'On' : 'Off',
                  onTap: () => openParentPin(context),
                ),
                _Tile(
                  icon: Icons.child_care_rounded,
                  title: 'Kids mode',
                  value: !store.hasPro || store.kidApps.isEmpty ? null : '${store.kidApps.length} app${store.kidApps.length == 1 ? '' : 's'}',
                  badge: !store.hasPro,
                  onTap: () => openKidsMode(context, status),
                ),
              ]),
              _Group('When it unlocks', [
                _Tile(
                  icon: Icons.hourglass_bottom_rounded,
                  title: 'Unlock time',
                  value: cfg.unlockMinutes == 0 ? 'Every time' : '${cfg.unlockMinutes} min',
                  onTap: () => _choose<int>(
                    context,
                    'After a correct answer, keep the app unlocked',
                    const {
                      0: 'Ask every time I open it',
                      5: 'For 5 minutes',
                      10: 'For 10 minutes',
                      15: 'For 15 minutes',
                      30: 'For 30 minutes',
                    },
                    cfg.unlockMinutes,
                    (v) => status.update(unlockMinutes: v),
                  ),
                ),
                _SwitchTile(
                  icon: Icons.replay_rounded,
                  title: 'Ask again when I leave the app',
                  subtitle: cfg.relockOnLeave
                      ? 'Closing the app ends the unlock'
                      : 'You can reopen it until the unlock time runs out, or the phone is locked for 5 minutes',
                  value: cfg.relockOnLeave,
                  onChanged: (v) => status.update(relockOnLeave: v),
                ),
                _Tile(
                  icon: Icons.lock_open_rounded,
                  title: 'Free pass after',
                  value: store.freePassAfter == 0 ? 'Never' : '${store.freePassAfter} misses',
                  onTap: () => _choose<int>(
                    context,
                    'Open the app anyway after',
                    const {2: '2 wrong answers', 3: '3 wrong answers', 5: '5 wrong answers', 0: 'Never'},
                    store.freePassAfter,
                    store.setFreePassAfter,
                  ),
                ),
                _SwitchTile(
                  icon: Icons.schedule_rounded,
                  title: 'Only lock during set hours',
                  subtitle: cfg.scheduleEnabled ? '${_fmt(context, cfg.scheduleStart)} – ${_fmt(context, cfg.scheduleEnd)}' : 'Locks all day',
                  value: cfg.scheduleEnabled,
                  // Set hours switch the lock off outside them, so a child must not be able to turn this on.
                  onChanged: (v) async {
                    if (!await askPin(context, reason: 'Lock hours need the parent PIN', always: true)) return;
                    await status.update(scheduleEnabled: v);
                  },
                  onTap: cfg.scheduleEnabled ? () => _editSchedule(context) : null,
                ),
              ]),
              _Group('Quiz', [
                _SwitchTile(
                  icon: Icons.timer_outlined,
                  title: 'Question timer',
                  subtitle: 'Running out of time counts as a miss',
                  value: store.timer,
                  onChanged: store.setTimer,
                ),
                _SwitchTile(
                  icon: Icons.menu_book_outlined,
                  title: 'Explain correct answers',
                  value: store.showExplanations,
                  onChanged: store.setExplanations,
                ),
                _Tile(
                  icon: Icons.notifications_none_rounded,
                  title: 'Nudges',
                  value: const {0: 'Off', 1: 'Evening + reel alerts', 4: '4 a day'}[cfg.nudges] ?? '4 a day',
                  onTap: () => _choose<int>(
                    context,
                    'Positive nudges and heads-ups when you scroll a lot',
                    const {4: '4 a day (morning to night)', 1: 'Evening summary only', 0: 'Off'},
                    cfg.nudges,
                    (v) async {
                      if (v > 0) await Native.requestNotificationPermission();
                      await status.update(nudges: v);
                    },
                  ),
                ),
                _SwitchTile(
                  icon: Icons.vibration_rounded,
                  title: 'Haptic feedback',
                  value: store.haptics,
                  onChanged: store.setHaptics,
                ),
                _Tile(
                  icon: Icons.edit_note_rounded,
                  title: 'My questions',
                  value: '${store.custom.length}',
                  badge: !store.hasPro,
                  onTap: () => openCustomQuestions(context),
                ),
              ]),
              _Group('Account', [
                _Tile(
                  icon: Icons.person_outline_rounded,
                  title: 'Name',
                  value: store.name.isEmpty ? 'Add' : store.name,
                  onTap: () => _editName(context),
                ),
                _Tile(
                  icon: Icons.local_cafe_outlined,
                  iconColor: context.lf.warm,
                  title: 'Support the developer',
                  onTap: () => Navigator.push(context, MaterialPageRoute(builder: (_) => const SupportScreen())),
                ),
              ]),
              _Group('Help', [
                _Tile(icon: Icons.phonelink_setup_rounded, title: 'Phone setup (Xiaomi, Oppo, Vivo…)', onTap: () => showPhoneSetup(context)),
                _Tile(icon: Icons.help_outline_rounded, title: 'Lock not showing?', onTap: () => _troubleshoot(context)),
                _Tile(
                  icon: Icons.star_outline_rounded,
                  title: 'Rate LockFeed',
                  onTap: () => launchUrl(Uri.parse(kPlayStoreUrl), mode: LaunchMode.externalApplication),
                ),
                _Tile(
                  icon: Icons.rate_review_outlined,
                  title: 'Send feedback',
                  onTap: () async {
                    final ok = await launchUrl(
                      Uri(scheme: 'mailto', path: kSupportEmail, queryParameters: {
                        'subject': 'LockFeed $kAppVersion feedback',
                        // Only how far setup got, so problems can be found. The user sees and can delete it.
                        'body': '\n\n---\nSetup on this phone (you can delete this):\n${store.setupSummary()}',
                      }),
                    ).catchError((_) => false);
                    if (!ok && context.mounted) {
                      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Email us at $kSupportEmail')));
                    }
                  },
                ),
                _Tile(
                  icon: Icons.system_update_rounded,
                  title: 'Check for updates',
                  value: kAppVersion,
                  onTap: () => Growth.checkUpdate(context, store, force: true),
                ),
                _Tile(icon: Icons.privacy_tip_outlined, title: 'Privacy', onTap: () => _privacy(context)),
                _Tile(icon: Icons.verified_outlined, title: 'Sources & disclaimer', onTap: () => openSources(context)),
                _Tile(icon: Icons.groups_outlined, title: 'Contributors', onTap: () => openContributors(context)),
                _Tile(
                  icon: Icons.code_rounded,
                  title: 'Source code',
                  onTap: () => launchUrl(Uri.parse(kSourceCodeUrl), mode: LaunchMode.externalApplication),
                ),
                _Tile(
                  icon: Icons.restart_alt_rounded,
                  iconColor: context.lf.danger,
                  title: 'Reset statistics',
                  onTap: () => _reset(context),
                ),
              ]),
              ]),
              const SizedBox(height: 20),
              Center(
                child: Text(
                  'LockFeed $kAppVersion • ${context.bank.totalAuthored}+ questions offline',
                  style: TextStyle(color: context.lf.muted, fontSize: 12),
                ),
              ),
            ],
          ),
        );
      },
    );
  }

  String _fmt(BuildContext context, int minutes) =>
      TimeOfDay(hour: minutes ~/ 60, minute: minutes % 60).format(context);

  Future<void> _editSchedule(BuildContext context) async {
    final cfg = status.config;
    final start = await showTimePicker(
      context: context,
      helpText: 'Start locking at',
      initialTime: TimeOfDay(hour: cfg.scheduleStart ~/ 60, minute: cfg.scheduleStart % 60),
    );
    if (start == null || !context.mounted) return;
    final end = await showTimePicker(
      context: context,
      helpText: 'Stop locking at',
      initialTime: TimeOfDay(hour: cfg.scheduleEnd ~/ 60, minute: cfg.scheduleEnd % 60),
    );
    if (end == null) return;
    status.update(scheduleStart: start.hour * 60 + start.minute, scheduleEnd: end.hour * 60 + end.minute);
  }

  Future<void> _editName(BuildContext context) async {
    final ctrl = TextEditingController(text: context.store.name);
    final v = await showDialog<String>(
      context: context,
      builder: (c) => AlertDialog(
        title: const Text('Your name'),
        content: TextField(controller: ctrl, autofocus: true, textCapitalization: TextCapitalization.words, maxLength: 24),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c), child: const Text('Cancel')),
          TextButton(onPressed: () => Navigator.pop(c, ctrl.text), child: const Text('Save')),
        ],
      ),
    );
    if (v != null && context.mounted) context.store.setName(v);
  }

  Future<void> _choose<T>(BuildContext context, String title, Map<T, String> options, T current, ValueChanged<T> onPick) async {
    final v = await showModalBottomSheet<T>(
      context: context,
      isScrollControlled: true,
      builder: (c) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(24, 0, 24, 8),
              child: Text(title, style: context.tt.titleMedium),
            ),
            for (final e in options.entries)
              ListTile(
                contentPadding: const EdgeInsets.symmetric(horizontal: 24),
                title: Text(e.value),
                trailing: e.key == current ? Icon(Icons.check_rounded, color: context.cs.primary) : null,
                onTap: () => Navigator.pop(c, e.key),
              ),
            const SizedBox(height: 8),
          ],
        ),
      ),
    );
    if (v != null) onPick(v);
  }

  void _troubleshoot(BuildContext context) {
    showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      builder: (c) => SafeArea(
        child: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(24, 0, 24, 16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('Lock not showing?', style: context.tt.titleLarge),
              const SizedBox(height: 12),
              const Text(
                '1. Make sure both lock switches are on for LockFeed: Usage access, and Display over other apps.\n\n'
                '2. Some phones (Xiaomi, Oppo, Vivo, Realme, OnePlus, Samsung) stop background services to save battery. '
                'Set LockFeed’s battery usage to “Unrestricted” / “No restrictions”, and allow Autostart if your phone has it.\n\n'
                '3. Open LockFeed once after restarting your phone if the lock doesn’t start by itself.\n\n'
                '4. Check that the app is in your Locked apps list and LockFeed isn’t paused or outside its active hours.',
                style: TextStyle(height: 1.4),
              ),
              const SizedBox(height: 16),
              FilledButton(onPressed: Native.openAccessibilitySettings, child: const Text('Lock switches')),
              const SizedBox(height: 8),
              OutlinedButton(onPressed: Native.openBatterySettings, child: const Text('Battery settings')),
              const SizedBox(height: 8),
              OutlinedButton(onPressed: Native.openAppSettings, child: const Text('LockFeed app info')),
            ],
          ),
        ),
      ),
    );
  }

  void _privacy(BuildContext context) {
    showDialog(
      context: context,
      builder: (c) => AlertDialog(
        title: const Text('Privacy'),
        content: const SingleChildScrollView(
          child: Text(
            'LockFeed has no accounts, no ads, no analytics and no servers.\n\n'
            'Usage access only tells LockFeed which app is open and for how long, so a quiz can be shown. It cannot '
            'read your screen. LockFeed does not use Accessibility, and never reads messages, text, images, '
            'keystrokes or notifications.\n\n'
            'Pro is billed by Google Play; LockFeed never sees your payment details.\n\n'
            'Your stats, settings and questions are stored only on this device. Uninstalling the app deletes them.',
            style: TextStyle(height: 1.4),
          ),
        ),
        actions: [TextButton(onPressed: () => Navigator.pop(c), child: const Text('OK'))],
      ),
    );
  }

  Future<void> _reset(BuildContext context) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: const Text('Reset statistics?'),
        content: const Text('Streaks, scores and mistake history will be cleared. Settings and locked apps stay.'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: const Text('Cancel')),
          TextButton(onPressed: () => Navigator.pop(c, true), child: const Text('Reset')),
        ],
      ),
    );
    if (ok == true && context.mounted) context.store.resetStats();
  }
}

class _Group extends StatelessWidget {
  const _Group(this.title, this.children);
  final String title;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(4, 22, 4, 8),
          child: Text(title, style: TextStyle(fontWeight: FontWeight.w700, color: lf.muted, fontSize: 13)),
        ),
        Container(
          decoration: BoxDecoration(
            color: lf.card,
            borderRadius: BorderRadius.circular(18),
            border: Border.all(color: lf.border),
          ),
          clipBehavior: Clip.antiAlias,
          child: Column(
            children: [
              for (var i = 0; i < children.length; i++) ...[
                if (i > 0) const Divider(indent: 56),
                children[i],
              ],
            ],
          ),
        ),
      ],
    );
  }
}

/// The optional exact Reels counter: an Accessibility service that sees each swipe. Google Pay blocks payments
/// while it's on, so it's off by default and this explains the trade-off before opening Android's switch.
class _ExactCounterTile extends StatefulWidget {
  const _ExactCounterTile();

  @override
  State<_ExactCounterTile> createState() => _ExactCounterTileState();
}

class _ExactCounterTileState extends State<_ExactCounterTile> with WidgetsBindingObserver {
  bool _on = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _check();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) _check();
  }

  Future<void> _check() async {
    final on = await Native.exactCounterEnabled();
    if (mounted) setState(() => _on = on);
  }

  Future<void> _open() async {
    final go = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(_on ? 'Turn off the exact count?' : 'Exact Reels count'),
        content: Text(
          _on
              ? 'Buddy will estimate Reels from the time you spend in Instagram and YouTube instead. '
                  'Google Pay works again after you restart your phone.'
              : 'Buddy normally estimates Reels from time. The exact count notices every swipe, using Android’s '
                  'Accessibility switch.\n\nImportant: Google Pay blocks payments while it is on. PhonePe and '
                  'Paytm are not affected. Turn it on only if you don’t pay with Google Pay on this phone.',
          style: const TextStyle(height: 1.4),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(c, false), child: const Text('Cancel')),
          FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(_on ? 'Turn off' : 'Turn on')),
        ],
      ),
    );
    if (go == true) await Native.openExactCounter();
  }

  @override
  Widget build(BuildContext context) => _Tile(
        icon: Icons.track_changes_rounded,
        title: 'Exact Reels count',
        value: _on ? 'On' : 'Off',
        onTap: _open,
      );
}

class _Tile extends StatelessWidget {
  const _Tile({required this.icon, required this.title, this.value, this.onTap, this.iconColor, this.badge = false});
  final IconData icon;
  final String title;
  final String? value;
  final VoidCallback? onTap;
  final Color? iconColor;
  final bool badge;

  @override
  Widget build(BuildContext context) {
    return ListTile(
      onTap: onTap,
      leading: Icon(icon, color: iconColor ?? context.lf.text),
      title: Row(children: [
        Flexible(child: Text(title, style: const TextStyle(fontSize: 15))),
        if (badge) ...[const SizedBox(width: 6), const ProBadge(small: true)],
      ]),
      trailing: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (value != null) Text(value!, style: TextStyle(color: context.lf.muted, fontSize: 13.5)),
          Icon(Icons.chevron_right_rounded, color: context.lf.muted),
        ],
      ),
    );
  }
}

class _SwitchTile extends StatelessWidget {
  const _SwitchTile({
    required this.icon,
    required this.title,
    required this.value,
    required this.onChanged,
    this.subtitle,
    this.onTap,
    this.badge = false,
  });
  final bool badge;
  final IconData icon;
  final String title;
  final String? subtitle;
  final bool value;
  final ValueChanged<bool> onChanged;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    return ListTile(
      onTap: onTap ?? () => onChanged(!value),
      leading: Icon(icon, color: context.lf.text),
      title: Row(children: [
        Flexible(child: Text(title, style: const TextStyle(fontSize: 15))),
        if (badge) ...[const SizedBox(width: 6), const ProBadge(small: true)],
      ]),
      subtitle: subtitle == null ? null : Text(subtitle!, style: TextStyle(color: context.lf.muted, fontSize: 12.5)),
      trailing: Switch(value: value, onChanged: onChanged),
    );
  }
}


/// The settings most people never need, kept one tap away so the main list stays short.
class _MoreSettings extends StatefulWidget {
  const _MoreSettings({required this.children});
  final List<Widget> children;

  @override
  State<_MoreSettings> createState() => _MoreSettingsState();
}

class _MoreSettingsState extends State<_MoreSettings> {
  bool _open = false;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const SizedBox(height: 22),
        Panel(
          flat: true,
          onTap: () => setState(() => _open = !_open),
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
          child: Row(
            children: [
              Icon(Icons.tune_rounded, color: lf.text),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text('More settings', style: TextStyle(fontWeight: FontWeight.w700)),
                    Text('Focus modes, unlock timing, quiz options, help', style: TextStyle(color: lf.muted, fontSize: 12.5)),
                  ],
                ),
              ),
              Icon(_open ? Icons.expand_less_rounded : Icons.expand_more_rounded, color: lf.muted),
            ],
          ),
        ),
        if (_open) ...widget.children,
      ],
    );
  }
}
