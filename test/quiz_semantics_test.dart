import 'package:flutter/material.dart';
import 'package:flutter/semantics.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:lockfeed/app/scope.dart';
import 'package:lockfeed/app/theme.dart';
import 'package:lockfeed/data/bank.dart';
import 'package:lockfeed/data/models.dart';
import 'package:lockfeed/data/store.dart';
import 'package:lockfeed/quiz/quiz_view.dart';
import 'package:lockfeed/quiz/session.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// Screen readers (TalkBack) must hear each answer as "Option A, answer text" and hear the result after a tap.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const question = Question(
    id: 'test:semantics',
    category: 'science',
    prompt: 'Which planet is closest to the Sun?',
    options: ['Venus', 'Mercury', 'Mars', 'Earth'],
    answer: 1,
  );

  Future<QuizSession> pumpQuiz(WidgetTester tester, {Question q = question}) async {
    // A phone-sized screen, so the bottom row of the big kids tiles is on screen and tap() can reach it.
    tester.view.physicalSize = const Size(1080, 2400);
    tester.view.devicePixelRatio = 3.0;
    addTearDown(tester.view.reset);
    SharedPreferences.setMockInitialValues({});
    final store = await Store.load();
    // compute() inside load() is a real isolate, which fake async never finishes.
    final bank = await tester.runAsync(() => QuestionBank.load()) as QuestionBank;
    final session = QuizSession(bank: bank, store: store, categories: const ['science'], pool: [q]);
    await tester.pumpWidget(
      MaterialApp(
        theme: kLightTheme,
        home: AppScope(
          store: store,
          bank: bank,
          child: Scaffold(
            body: QuizView(session: session, title: 'Quiz', onBack: () {}, footer: (_) => const SizedBox()),
          ),
        ),
      ),
    );
    await tester.pump(const Duration(milliseconds: 100));
    return session;
  }

  // The session shuffles the options, so look up where each answer ended up.
  String labelFor(QuizSession session, int optionIndex) =>
      'Option ${String.fromCharCode(65 + optionIndex)}, ${session.question.options[optionIndex]}';

  testWidgets('each answer is read as "Option A, answer text" and is a button', (tester) async {
    final handle = tester.ensureSemantics();
    final session = await pumpQuiz(tester);

    for (var i = 0; i < session.question.options.length; i++) {
      final node = tester.getSemantics(find.bySemanticsLabel(labelFor(session, i)));
      expect(node.flagsCollection.isButton, isTrue);
      expect(node.getSemanticsData().hasAction(SemanticsAction.tap), isTrue);
    }
    session.pauseTimer(); // still asking, so the countdown is running
    handle.dispose();
  });

  testWidgets('a right answer is announced as correct', (tester) async {
    final handle = tester.ensureSemantics();
    final session = await pumpQuiz(tester);
    final right = session.question.answer;

    await tester.tap(find.bySemanticsLabel(labelFor(session, right)));
    await tester.pump(const Duration(milliseconds: 500));

    expect(find.bySemanticsLabel('${labelFor(session, right)}, correct answer'), findsOneWidget);
    // The result text is a live region, so it is read out without the user hunting for it.
    final result = tester.getSemantics(find.bySemanticsLabel(RegExp(r'^Correct\.')));
    expect(result.flagsCollection.isLiveRegion, isTrue);
    handle.dispose();
  });

  testWidgets('a wrong answer says wrong and reads out the right one', (tester) async {
    final handle = tester.ensureSemantics();
    final session = await pumpQuiz(tester);
    final right = session.question.answer;
    final wrong = right == 0 ? 1 : 0;

    await tester.tap(find.bySemanticsLabel(labelFor(session, wrong)));
    await tester.pump(const Duration(milliseconds: 500));

    expect(find.bySemanticsLabel('${labelFor(session, wrong)}, your answer, wrong'), findsOneWidget);
    expect(find.bySemanticsLabel('${labelFor(session, right)}, correct answer'), findsOneWidget);
    final result = tester.getSemantics(find.bySemanticsLabel(RegExp(r'^Wrong, the answer is ')));
    expect(result.flagsCollection.isLiveRegion, isTrue);
    expect(result.label, contains('the answer is ${session.question.correctText}'));
    handle.dispose();
  });

  testWidgets('the streak line is part of the spoken result', (tester) async {
    final handle = tester.ensureSemantics();
    final session = await pumpQuiz(tester);
    session.streak = 1; // the next right answer makes it 2 in a row

    await tester.tap(find.bySemanticsLabel(labelFor(session, session.question.answer)));
    await tester.pump(const Duration(milliseconds: 500));

    expect(find.bySemanticsLabel(RegExp(r'^Correct\..*2 in a row!$')), findsOneWidget);
    handle.dispose();
  });

  testWidgets('an explanation starting with "Answer: " is still read out', (tester) async {
    final handle = tester.ensureSemantics();
    const tricky = Question(
      id: 'test:semantics-answer-prefix',
      category: 'science',
      prompt: 'Which planet is closest to the Sun?',
      options: ['Venus', 'Mercury', 'Mars', 'Earth'],
      answer: 1,
      explanation: 'Answer: Mercury, because it orbits closest to the Sun.',
    );
    final session = await pumpQuiz(tester, q: tricky);
    final right = session.question.answer;
    final wrong = right == 0 ? 1 : 0;

    await tester.tap(find.bySemanticsLabel(labelFor(session, wrong)));
    await tester.pump(const Duration(milliseconds: 500));

    final result = tester.getSemantics(find.bySemanticsLabel(RegExp(r'^Wrong, the answer is ')));
    expect(result.label, contains('Answer: Mercury, because it orbits closest to the Sun.'));
    handle.dispose();
  });

  testWidgets('a tall question still announces the result', (tester) async {
    final handle = tester.ensureSemantics();
    // Enough options that the feedback panel only exists far below the fold.
    const tall = Question(
      id: 'test:semantics-tall',
      category: 'science',
      prompt: 'Which of these is the right one?',
      options: ['Right', 'W1', 'W2', 'W3', 'W4', 'W5', 'W6', 'W7', 'W8', 'W9', 'W10', 'W11', 'W12', 'W13'],
      answer: 0,
    );
    final session = await pumpQuiz(tester, q: tall);

    // Answer straight through the session: the right option is shuffled and may
    // sit off screen, where tap() cannot reach it.
    session.answer(session.question.answer);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump(const Duration(milliseconds: 300));

    expect(find.bySemanticsLabel(RegExp(r'^Correct\.')), findsOneWidget);
    handle.dispose();
  });

  testWidgets('the big kids buttons are read the same way', (tester) async {
    final handle = tester.ensureSemantics();
    const kids = Question(
      id: 'test:semantics-kids',
      category: 'kids',
      prompt: 'How many legs does a dog have?',
      options: ['2', '4', '6', '8'],
      answer: 1,
    );
    final session = await pumpQuiz(tester, q: kids);
    final right = session.question.answer;

    for (var i = 0; i < session.question.options.length; i++) {
      expect(find.bySemanticsLabel(labelFor(session, i)), findsOneWidget);
    }
    await tester.tap(find.bySemanticsLabel(labelFor(session, right)));
    await tester.pump(const Duration(milliseconds: 500));
    expect(find.bySemanticsLabel('${labelFor(session, right)}, correct answer'), findsOneWidget);
    handle.dispose();
  });
}
