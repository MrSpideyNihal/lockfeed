import 'package:flutter/material.dart';

import '../app/native.dart';
import '../app/theme.dart';
import 'widgets.dart';

/// Packages we suggest locking by default when they're installed.
const kSuggestedPackages = {
  'com.instagram.android',
  'com.facebook.katana',
  'com.facebook.lite',
  'com.google.android.youtube',
  'com.twitter.android',
  'com.snapchat.android',
  'com.zhiliaoapp.musically',
  'com.ss.android.ugc.trill',
  'com.reddit.frontpage',
  'com.pinterest',
  'in.mohalla.video',
  'com.eterno.shortvideos',
  'com.instagram.barcelona',
  'com.netflix.mediaclient',
  'tv.twitch.android.app',
  'com.linkedin.android',
};

/// Searchable list of launcher apps with lock toggles. Suggested apps float to the top.
class AppPickerList extends StatefulWidget {
  const AppPickerList({super.key, required this.selected, required this.onChanged, this.header, this.limit, this.onLimit});
  final Set<String> selected;
  final ValueChanged<Set<String>> onChanged;
  final Widget? header;

  /// Max apps that can be selected (free plan); [onLimit] runs when exceeded.
  final int? limit;
  final VoidCallback? onLimit;

  @override
  State<AppPickerList> createState() => _AppPickerListState();
}

class _AppPickerListState extends State<AppPickerList> {
  List<AppInfo>? _apps;
  String _query = '';
  late final Set<String> _pinned = Set.of(widget.selected);

  @override
  void initState() {
    super.initState();
    Native.installedApps(refresh: true).then((a) {
      if (mounted) setState(() => _apps = a);
    });
  }

  /// How many selected apps count towards [AppPickerList.limit]: only the ones listed here. A locked app that
  /// was uninstalled isn't listed, so it can't be unticked and must not use up a slot. It stays in the set, so
  /// it is locked again if it comes back.
  int get _counted {
    final apps = _apps;
    if (apps == null) return widget.selected.length;
    final listed = {for (final a in apps) a.package};
    return widget.selected.where(listed.contains).length;
  }

  void _toggle(String pkg, bool on) {
    final limit = widget.limit;
    if (on && limit != null && _counted >= limit) {
      widget.onLimit?.call();
      return;
    }
    final s = Set.of(widget.selected);
    on ? s.add(pkg) : s.remove(pkg);
    widget.onChanged(s);
  }

  @override
  Widget build(BuildContext context) {
    final apps = _apps;
    final q = _query.toLowerCase();
    final filtered = apps?.where((a) => q.isEmpty || a.label.toLowerCase().contains(q)).toList() ?? [];
    final suggested = filtered.where((a) => kSuggestedPackages.contains(a.package) || _pinned.contains(a.package)).toList();
    final rest = filtered.where((a) => !suggested.contains(a)).toList();

    return CustomScrollView(
      slivers: [
        if (widget.header != null) SliverToBoxAdapter(child: widget.header),
        SliverToBoxAdapter(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(20, 4, 20, 8),
            child: TextField(
              onChanged: (v) => setState(() => _query = v),
              decoration: const InputDecoration(prefixIcon: Icon(Icons.search_rounded), hintText: 'Search apps'),
            ),
          ),
        ),
        if (apps == null)
          const SliverFillRemaining(child: Center(child: CircularProgressIndicator()))
        else if (filtered.isEmpty)
          const SliverFillRemaining(
            hasScrollBody: false,
            child: EmptyState(icon: Icons.apps_rounded, title: 'No apps found', body: 'Try a different search.'),
          )
        else ...[
          if (suggested.isNotEmpty) _label(context, q.isEmpty ? 'Suggested & selected' : 'Selected & suggested'),
          _list(suggested),
          if (rest.isNotEmpty) _label(context, 'All apps'),
          _list(rest),
          SliverToBoxAdapter(child: SizedBox(height: 24 + MediaQuery.paddingOf(context).bottom)),
        ],
      ],
    );
  }

  Widget _label(BuildContext context, String t) => SliverToBoxAdapter(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(24, 14, 24, 6),
          child: Text(t.toUpperCase(),
              style: TextStyle(fontSize: 12, letterSpacing: 0.6, fontWeight: FontWeight.w700, color: context.lf.muted)),
        ),
      );

  Widget _list(List<AppInfo> items) => SliverList.builder(
        itemCount: items.length,
        itemBuilder: (context, i) {
          final a = items[i];
          final on = widget.selected.contains(a.package);
          return ListTile(
            contentPadding: const EdgeInsets.symmetric(horizontal: 20),
            leading: AppIcon(a.package, size: 40, label: a.label),
            title: Text(a.label, maxLines: 1, overflow: TextOverflow.ellipsis),
            trailing: Switch(value: on, onChanged: (v) => _toggle(a.package, v)),
            onTap: () => _toggle(a.package, !on),
          );
        },
      );
}
