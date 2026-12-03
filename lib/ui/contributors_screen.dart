import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart' show AssetBundle, rootBundle;
import 'package:url_launcher/url_launcher.dart';

import '../app/theme.dart';
import 'widgets.dart';

/// Same repo link as Settings > Source code (kept local so this screen is self-contained).
const _kSourceCodeUrl = 'https://github.com/MrSpideyNihal/lockfeed';

/// One person in assets/contributors.json: their GitHub username, plus a name if they
/// chose to add one. Anyone can ask to be removed or to change how their name shows.
class Contributor {
  const Contributor({required this.github, this.name});
  final String github;
  final String? name;

  factory Contributor.fromJson(Map<String, dynamic> json) =>
      Contributor(github: json['github'] as String, name: json['name'] as String?);

  String get label => name == null || name!.isEmpty ? '@$github' : '$name (@$github)';

  /// Initials for the avatar, from the name when there is one, else the username.
  /// No avatar images: LockFeed promises that nothing leaves the phone.
  String get initials {
    final source = name == null || name!.isEmpty ? github : name!;
    final parts = source.trim().split(RegExp(r'\s+')).where((p) => p.isNotEmpty).toList();
    if (parts.isEmpty) return '?';
    if (parts.length == 1) return parts.first.substring(0, 1).toUpperCase();
    return (parts.first.substring(0, 1) + parts.last.substring(0, 1)).toUpperCase();
  }
}

/// The bundled list: only people with at least one merged PR, added by the maintainer at
/// merge time. Loaded from the asset bundle - never from the network.
Future<List<Contributor>> loadContributors({AssetBundle? bundle}) async {
  final raw = await (bundle ?? rootBundle).loadString('assets/contributors.json');
  final list = (jsonDecode(raw) as List).map((e) => Contributor.fromJson(e as Map<String, dynamic>)).toList();
  // Simple and fair: alphabetical by GitHub username.
  list.sort((a, b) => a.github.toLowerCase().compareTo(b.github.toLowerCase()));
  return list;
}

Future<void> openContributors(BuildContext context) async {
  final contributors = await loadContributors();
  if (!context.mounted) return;
  await Navigator.of(context).push(MaterialPageRoute(builder: (_) => ContributorsScreen(contributors: contributors)));
}

class ContributorsScreen extends StatelessWidget {
  const ContributorsScreen({super.key, required this.contributors});
  final List<Contributor> contributors;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    return Scaffold(
      appBar: AppBar(title: const Text('Contributors')),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(20, 8, 20, 32),
        children: [
          Panel(
            color: lf.accentSoft,
            borderColor: Colors.transparent,
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Icon(Icons.groups_outlined, color: context.cs.primary),
                const SizedBox(width: 12),
                const Expanded(
                  child: Text(
                    'LockFeed is built in the open by these people',
                    style: TextStyle(fontWeight: FontWeight.w700, fontSize: 16),
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 12),
          Text(
            'Everyone here has at least one merged contribution. Names are listed alphabetically by GitHub username.',
            style: TextStyle(color: lf.muted, height: 1.4),
          ),
          const SizedBox(height: 12),
          for (final c in contributors) ...[
            Panel(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
              child: Row(
                children: [
                  CircleAvatar(
                    backgroundColor: lf.accentSoft,
                    child: Text(c.initials, style: TextStyle(color: lf.text, fontWeight: FontWeight.w700)),
                  ),
                  const SizedBox(width: 12),
                  Expanded(child: Text(c.label, style: const TextStyle(fontWeight: FontWeight.w600))),
                ],
              ),
            ),
            const SizedBox(height: 8),
          ],
          const SizedBox(height: 8),
          Panel(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
            onTap: () => launchUrl(Uri.parse(_kSourceCodeUrl), mode: LaunchMode.externalApplication),
            child: Row(
              children: [
                Icon(Icons.code_rounded, color: context.cs.primary),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text('Become a contributor', style: TextStyle(fontWeight: FontWeight.w600)),
                      Text(
                        'Pick an issue on GitHub and ask to be assigned.',
                        style: TextStyle(color: lf.muted, fontSize: 12.5),
                      ),
                    ],
                  ),
                ),
                Icon(Icons.open_in_new_rounded, size: 18, color: lf.muted),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
