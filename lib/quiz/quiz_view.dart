import 'package:flutter/material.dart';

import '../ui/celebrate.dart';
import '../app/theme.dart';
import '../data/categories.dart';
import '../data/models.dart';
import '../ui/sources_screen.dart';
import '../ui/widgets.dart';
import 'chess_view.dart';
import 'match_view.dart';
import 'path_view.dart';
import 'piano_view.dart';
import 'session.dart';

/// Question + answers + feedback. The parent supplies the bottom action.
class QuizView extends StatefulWidget {
  const QuizView({
    super.key,
    required this.session,
    required this.title,
    required this.onBack,
    required this.footer,
    this.onTitleTap,
    this.progressLabel,
    this.progress,
  });

  final QuizSession session;
  final String title;
  final VoidCallback onBack;

  /// Tapping the title (e.g. to switch topic). Shows a small swap icon when set.
  final VoidCallback? onTitleTap;
  final Widget Function(BuildContext context) footer;
  final String? progressLabel;
  final double? progress;

  @override
  State<QuizView> createState() => _QuizViewState();
}

class _QuizViewState extends State<QuizView> {
  final ScrollController _scroll = ScrollController();
  QuizPhase _phase = QuizPhase.asking;

  QuizSession get session => widget.session;

  @override
  void dispose() {
    _scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: session,
      builder: (context, _) {
        final q = session.question;
        // A tall question leaves the result panel below the fold, where the lazy
        // list never builds it and TalkBack never announces it: scroll to it.
        if (session.phase != QuizPhase.asking && _phase == QuizPhase.asking) {
          WidgetsBinding.instance.addPostFrameCallback((_) {
            if (!mounted || _scroll.positions.length != 1) return;
            _scroll.animateTo(_scroll.position.maxScrollExtent,
                duration: const Duration(milliseconds: 250), curve: Curves.easeOut);
          });
        }
        _phase = session.phase;
        final lf = context.lf;
        final cat = categoryById(q.category);
        return Column(
          children: [
            Padding(
              padding: const EdgeInsets.fromLTRB(4, 4, 16, 0),
              child: Row(
                children: [
                  IconButton(onPressed: widget.onBack, icon: const Icon(Icons.arrow_back_rounded)),
                  Expanded(
                    child: GestureDetector(
                      onTap: session.phase == QuizPhase.asking ? widget.onTitleTap : null,
                      child: Row(
                        children: [
                          Flexible(
                            child: Text(widget.title, style: context.tt.titleMedium, maxLines: 1, overflow: TextOverflow.ellipsis),
                          ),
                          if (widget.onTitleTap != null && session.phase == QuizPhase.asking) ...[
                            const SizedBox(width: 6),
                            Icon(Icons.swap_horiz_rounded, size: 18, color: lf.muted),
                          ],
                        ],
                      ),
                    ),
                  ),
                  if (session.useTimer && session.phase == QuizPhase.asking)
                    TimerPill(seconds: session.secondsLeft, total: session.secondsTotal),
                ],
              ),
            ),
            if (widget.progress != null)
              Padding(
                padding: const EdgeInsets.fromLTRB(20, 8, 20, 0),
                child: Row(
                  children: [
                    Expanded(
                      child: ClipRRect(
                        borderRadius: BorderRadius.circular(8),
                        child: TweenAnimationBuilder<double>(
                          tween: Tween(end: widget.progress!),
                          duration: const Duration(milliseconds: 400),
                          builder: (_, v, _) => LinearProgressIndicator(
                            value: v,
                            minHeight: 6,
                            backgroundColor: lf.border,
                          ),
                        ),
                      ),
                    ),
                    if (widget.progressLabel != null) ...[
                      const SizedBox(width: 12),
                      Text(widget.progressLabel!, style: TextStyle(color: lf.muted, fontSize: 12, fontWeight: FontWeight.w600)),
                    ],
                  ],
                ),
              ),
            Expanded(
              child: Stack(
                children: [
                  Positioned.fill(
                    child: AnimatedSwitcher(
                duration: const Duration(milliseconds: 260),
                transitionBuilder: (child, a) => FadeTransition(
                  opacity: a,
                  child: SlideTransition(
                    position: Tween(begin: const Offset(0.04, 0), end: Offset.zero).animate(a),
                    child: child,
                  ),
                ),
                child: ListView(
                  controller: _scroll,
                  key: ValueKey('${q.id}#${session.asked}'),
                  padding: const EdgeInsets.fromLTRB(20, 16, 20, 24),
                  children: [
                    Row(
                      children: [
                        Pill(q.topic ?? cat.name, color: cat.color),
                        const Spacer(),
                        _Difficulty(q.difficulty),
                      ],
                    ),
                    if (showsGovDisclaimer(q.category, q.topic)) const DisclaimerLine(compact: true),
                    const SizedBox(height: 14),
                    if (q.isChess)
                      ..._chess(context, q)
                    else if (q.isPath)
                      ..._path(context, q)
                    else if (q.isPiano)
                      ..._piano(context, q)
                    else if (q.isMatch)
                      ..._match(context, q)
                    else
                      ..._mcq(context, q),
                    if (session.phase != QuizPhase.asking) _Feedback(session: session),
                  ],
                ),
                    ),
                  ),
                  if (session.phase == QuizPhase.correct)
                    Positioned.fill(child: ConfettiBurst(key: ValueKey('c${q.id}#${session.asked}'))),
                ],
              ),
            ),
            SafeArea(
              top: false,
              child: Padding(padding: const EdgeInsets.fromLTRB(20, 0, 20, 12), child: widget.footer(context)),
            ),
          ],
        );
      },
    );
  }

  List<Widget> _chess(BuildContext context, Question q) {
    final p = q.chess!;
    return [
      Text(p.title, style: context.tt.headlineSmall),
      const SizedBox(height: 2),
      Text(p.subtitle, style: TextStyle(color: context.lf.muted)),
      const SizedBox(height: 14),
      ChessPuzzleView(
        puzzle: p,
        locked: session.phase != QuizPhase.asking,
        haptics: session.store.haptics,
        onResult: session.solved,
      ),
    ];
  }

  List<Widget> _match(BuildContext context, Question q) {
    return [
      Text(q.prompt,
          style: context.tt.titleLarge
              ?.copyWith(fontWeight: FontWeight.w600, height: 1.35, fontSize: q.category == 'kids' ? 26 : null)),
      const SizedBox(height: 16),
      MatchView(
        key: ValueKey(q.id),
        task: q.match!,
        locked: session.phase != QuizPhase.asking,
        haptics: session.store.haptics,
        onResult: session.solved,
      ),
    ];
  }

  List<Widget> _piano(BuildContext context, Question q) {
    return [
      Text(q.prompt, style: context.tt.titleLarge?.copyWith(fontWeight: FontWeight.w600, height: 1.35)),
      const SizedBox(height: 16),
      PianoView(
        key: ValueKey(q.id),
        task: q.piano!,
        locked: session.phase != QuizPhase.asking,
        haptics: session.store.haptics,
        onResult: session.solved,
      ),
    ];
  }

  List<Widget> _path(BuildContext context, Question q) {
    return [
      Text('Connect the path', style: context.tt.headlineSmall),
      const SizedBox(height: 2),
      Text(q.prompt, style: TextStyle(color: context.lf.muted)),
      const SizedBox(height: 14),
      PathPuzzleView(
        puzzle: q.path!,
        locked: session.phase != QuizPhase.asking,
        haptics: session.store.haptics,
        onResult: session.solved,
      ),
    ];
  }

  /// Kids' questions: large type, and picture or number answers as four big buttons instead of a list.
  List<Widget> _kidMcq(BuildContext context, Question q) {
    final big = q.options.every((o) => o.runes.length <= 3);
    return [
      Text(q.prompt,
          textAlign: TextAlign.center,
          style: context.tt.headlineSmall?.copyWith(fontWeight: FontWeight.w700, height: 1.4, fontSize: 30)),
      const SizedBox(height: 20),
      if (big)
        GridView.count(
          crossAxisCount: 2,
          shrinkWrap: true,
          physics: const NeverScrollableScrollPhysics(),
          mainAxisSpacing: 12,
          crossAxisSpacing: 12,
          childAspectRatio: 1.35,
          children: [
            for (var i = 0; i < q.options.length; i++)
              _KidTile(
                index: i,
                text: q.options[i],
                state: _optionState(i),
                onTap: session.phase == QuizPhase.asking ? () => session.answer(i) : null,
              ),
          ],
        )
      else
        for (var i = 0; i < q.options.length; i++) ...[
          _OptionTile(
            index: i,
            text: q.options[i],
            state: _optionState(i),
            large: true,
            onTap: session.phase == QuizPhase.asking ? () => session.answer(i) : null,
          ),
          const SizedBox(height: 12),
        ],
      const SizedBox(height: 10),
    ];
  }

  List<Widget> _mcq(BuildContext context, Question q) {
    if (q.category == 'kids') return _kidMcq(context, q);
    return [
      Text(q.prompt, style: context.tt.titleLarge?.copyWith(fontWeight: FontWeight.w600, height: 1.35)),
      if (q.code != null) ...[
        const SizedBox(height: 14),
        _CodeBlock(q.code!),
      ],
      if (q.isStroop) ...[
        const SizedBox(height: 14),
        Panel(
          flat: true,
          padding: const EdgeInsets.symmetric(vertical: 28),
          child: Center(
            child: Text(
              q.stroopWord!,
              style: TextStyle(fontSize: 54, fontWeight: FontWeight.w900, letterSpacing: 2, color: Color(q.stroopInk!)),
            ),
          ),
        ),
      ],
      const SizedBox(height: 18),
      for (var i = 0; i < q.options.length; i++) ...[
        _OptionTile(
          index: i,
          text: q.options[i],
          state: _optionState(i),
          onTap: session.phase == QuizPhase.asking ? () => session.answer(i) : null,
        ),
        const SizedBox(height: 10),
      ],
    ];
  }

  _OptState _optionState(int i) {
    if (session.phase == QuizPhase.asking) return _OptState.idle;
    if (i == session.question.answer) return _OptState.correct;
    if (i == session.picked) return _OptState.wrong;
    return _OptState.dimmed;
  }
}

enum _OptState { idle, correct, wrong, dimmed }

/// What a screen reader says for one answer, "Option A, the answer text", plus the result once it is known.
String _optionLabel(int index, String text, _OptState state) {
  final base = 'Option ${String.fromCharCode(65 + index)}, $text';
  return switch (state) {
    _OptState.correct => '$base, correct answer',
    _OptState.wrong => '$base, your answer, wrong',
    _ => base,
  };
}

class _OptionTile extends StatelessWidget {
  const _OptionTile({required this.index, required this.text, required this.state, this.onTap, this.large = false});
  final int index;
  final String text;

  /// Kids mode: bigger text and more room to tap.
  final bool large;
  final _OptState state;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    final (bg, border, badgeBg, badgeFg) = switch (state) {
      _OptState.correct => (lf.successSoft, lf.success, lf.success, Colors.white),
      _OptState.wrong => (lf.dangerSoft, lf.danger, lf.danger, Colors.white),
      _OptState.dimmed => (lf.card, lf.border, lf.bg, lf.muted),
      _OptState.idle => (lf.card, lf.border, lf.bg, lf.text),
    };
    return Semantics(
      button: true,
      enabled: onTap != null,
      label: _optionLabel(index, text, state),
      onTap: onTap,
      excludeSemantics: true,
      child: AnimatedOpacity(
        duration: const Duration(milliseconds: 200),
        opacity: state == _OptState.dimmed ? 0.6 : 1,
        child: Panel(
          flat: true,
          onTap: onTap,
          color: bg,
          borderColor: border,
          radius: 14,
          padding: EdgeInsets.symmetric(horizontal: 12, vertical: large ? 18 : 12),
          child: Row(
            children: [
              AnimatedContainer(
                duration: const Duration(milliseconds: 200),
                width: 30,
                height: 30,
                alignment: Alignment.center,
                decoration: BoxDecoration(color: badgeBg, shape: BoxShape.circle, border: Border.all(color: lf.border)),
                child: Text(String.fromCharCode(65 + index), style: TextStyle(fontWeight: FontWeight.w700, color: badgeFg)),
              ),
              const SizedBox(width: 12),
              Expanded(child: Text(text, style: TextStyle(fontSize: large ? 21 : 15.5, height: 1.3, fontWeight: large ? FontWeight.w600 : null))),
              if (state == _OptState.correct) Icon(Icons.check_circle_rounded, color: lf.success),
              if (state == _OptState.wrong) Icon(Icons.cancel_rounded, color: lf.danger),
            ],
          ),
        ),
      ),
    );
  }
}

/// One big answer button for kids: a picture, a colour or a number.
class _KidTile extends StatelessWidget {
  const _KidTile({required this.index, required this.text, required this.state, this.onTap});
  final int index;
  final String text;
  final _OptState state;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final lf = context.lf;
    final (bg, border) = switch (state) {
      _OptState.correct => (lf.successSoft, lf.success),
      _OptState.wrong => (lf.dangerSoft, lf.danger),
      _ => (lf.card, lf.border),
    };
    return Semantics(
      button: true,
      enabled: onTap != null,
      label: _optionLabel(index, text, state),
      onTap: onTap,
      excludeSemantics: true,
      child: AnimatedOpacity(
        duration: const Duration(milliseconds: 200),
        opacity: state == _OptState.dimmed ? 0.45 : 1,
        child: Panel(
          flat: true,
          onTap: onTap,
          color: bg,
          borderColor: border,
          radius: 20,
          padding: EdgeInsets.zero,
          child: Center(child: Text(text, style: const TextStyle(fontSize: 58, height: 1.1, fontWeight: FontWeight.w700))),
        ),
      ),
    );
  }
}

class _CodeBlock extends StatelessWidget {
  const _CodeBlock(this.code);
  final String code;

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: dark ? const Color(0xFF0A0E17) : const Color(0xFFF1F4FA),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: context.lf.border),
      ),
      child: SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        child: Text(
          code,
          style: TextStyle(fontFamily: 'monospace', fontSize: 14, height: 1.45, color: context.lf.text),
        ),
      ),
    );
  }
}

class _Difficulty extends StatelessWidget {
  const _Difficulty(this.level);
  final int level;

  @override
  Widget build(BuildContext context) {
    final label = ['Easy', 'Medium', 'Hard'][(level - 1).clamp(0, 2)];
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        for (var i = 1; i <= 3; i++)
          Container(
            width: 6,
            height: 6 + i * 3.0,
            margin: const EdgeInsets.only(right: 2),
            decoration: BoxDecoration(
              color: i <= level ? context.cs.primary : context.lf.border,
              borderRadius: BorderRadius.circular(2),
            ),
          ),
        const SizedBox(width: 6),
        Text(label, style: TextStyle(fontSize: 12, color: context.lf.muted, fontWeight: FontWeight.w600)),
      ],
    );
  }
}

class _Feedback extends StatefulWidget {
  const _Feedback({required this.session});
  final QuizSession session;

  @override
  State<_Feedback> createState() => _FeedbackState();
}

class _FeedbackState extends State<_Feedback> {
  // Picked once per answer, so a rebuild doesn't change the words under you.
  final String _title = Cheers.title();
  final String _line = Cheers.line();

  @override
  Widget build(BuildContext context) {
    final session = widget.session;
    final lf = context.lf;
    final ok = session.phase == QuizPhase.correct;
    final q = session.question;
    final showExp = session.store.showExplanations || !ok;
    final title = ok
        ? _title
        : session.timedOut
            ? 'Time’s up'
            : 'Not quite';
    final streak = ok ? Cheers.streakLine(session.streak) : null;
    final lines = <String>[
      if (ok) _line,
      if (!ok) 'Answer: ${q.correctText}',
      if (showExp && q.explanation != null && q.explanation!.isNotEmpty) q.explanation!,
    ];
    final head = ok
        ? 'Correct'
        : '${session.timedOut ? "Time's up" : 'Wrong'}, the answer is ${q.correctText}';
    // Only the generated answer line is left out (head already says it); a typed
    // explanation must always be read, even one that starts with "Answer: ".
    final spoken = [
      head,
      if (ok) _line,
      if (showExp && q.explanation != null && q.explanation!.isNotEmpty) q.explanation!,
      ?streak,
    ].join('. ');
    return Semantics(
      liveRegion: true,
      container: true,
      label: spoken,
      excludeSemantics: true,
      child: TweenAnimationBuilder<double>(
        tween: Tween(begin: 0, end: 1),
        duration: Duration(milliseconds: ok ? 420 : 280),
        curve: ok ? Curves.easeOutBack : Curves.easeOut,
        builder: (context, v, child) => Opacity(
          opacity: v.clamp(0, 1),
          child: Transform.translate(
            offset: Offset(0, 12 * (1 - v)),
            child: Transform.scale(scale: ok ? 0.92 + 0.08 * v : 1, child: child),
          ),
        ),
        child: Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Panel(
              color: ok ? lf.successSoft : lf.dangerSoft,
              borderColor: (ok ? lf.success : lf.danger).withValues(alpha: 0.35),
              child: Row(
                crossAxisAlignment: ok ? CrossAxisAlignment.center : CrossAxisAlignment.start,
                children: [
                  if (ok)
                    const HappyBuddy(size: 54)
                  else
                    Icon(Icons.info_rounded, color: lf.danger),
                  SizedBox(width: ok ? 14 : 10),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          title,
                          style: ok
                              ? TextStyle(fontFamily: kHand, fontSize: 30, height: 1.05, color: lf.success)
                              : TextStyle(fontWeight: FontWeight.w700, color: lf.danger),
                        ),
                        if (streak != null) ...[
                          const SizedBox(height: 4),
                          Row(
                            children: [
                              Icon(Icons.local_fire_department_rounded, size: 18, color: lf.warm),
                              const SizedBox(width: 4),
                              Text(streak, style: TextStyle(fontWeight: FontWeight.w800, color: lf.warm)),
                            ],
                          ),
                        ],
                        for (final l in lines) ...[
                          const SizedBox(height: 4),
                          Text(l, style: const TextStyle(height: 1.35)),
                        ],
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
      ),
    );
  }
}
