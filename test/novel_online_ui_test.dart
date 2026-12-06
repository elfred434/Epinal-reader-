import 'dart:io';
import 'package:epinal_reader/novel_online.dart';
import 'package:epinal_reader/novel_online_page.dart';
import 'package:epinal_reader/storage.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class FakeNovelApi extends NovelApi {
  @override
  Future<(List<OnlineNovel>, bool, bool)> browse({
    int page = 1,
    String search = '',
    String genre = '',
    String status = '',
    String sort = '',
  }) async => (
    [
      const OnlineNovel(
        slug: 'roman',
        title: 'Mon roman',
        author: 'Une autrice',
        description: 'Une histoire',
        chapterCount: 1,
      ),
    ],
    false,
    false,
  );
  @override
  Future<(List<OnlineChapter>, bool)> chapters(
    String slug, {
    bool requireFresh = false,
  }) async => ([const OnlineChapter(1, 'Première page')], false);
  @override
  Future<(List<String>, bool)> content(
    String slug,
    num number, {
    bool requireFresh = false,
  }) async => (['Une <em>belle</em> journée.'], false);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('catalogue puis lecture d’un chapitre via le service', (
    tester,
  ) async {
    SharedPreferences.setMockInitialValues({});
    final root = Directory.systemTemp.createTempSync('epinal-online-ui-');
    final dir = Directory('${root.path}/books')..createSync();
    final api = FakeNovelApi();
    try {
      final library = Library()
        ..dir = dir
        ..prefs = await SharedPreferences.getInstance();
      await tester.pumpWidget(
        MaterialApp(
          home: NovelOnlinePage(library: library, api: api),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('Mon roman'), findsOneWidget);
      await tester.tap(find.text('Mon roman'));
      await tester.pump();
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 300)),
      );
      for (var i = 0; i < 6; i++) {
        await tester.pump(const Duration(milliseconds: 100));
        await tester.runAsync(
          () => Future<void>.delayed(const Duration(milliseconds: 100)),
        );
      }
      await tester.pump();
      expect(find.text('Ajouter à ma bibliothèque'), findsOneWidget);
      await tester.tap(find.text('Ajouter à ma bibliothèque'));
      await tester.pumpAndSettle();
      expect(library.books, hasLength(1));
      expect(library.books.single.onlinePending, isTrue);
      expect(library.file(library.books.single).existsSync(), isFalse);
      expect(
        find.text('Dans votre bibliothèque · chapitres non téléchargés'),
        findsOneWidget,
      );
      expect(find.text('Télécharger les chapitres'), findsOneWidget);
      await tester.drag(find.byType(CustomScrollView), const Offset(0, -500));
      await tester.pump(const Duration(milliseconds: 300));
      expect(find.text('Première page'), findsOneWidget);
      await tester.tap(find.text('Première page'));
      await tester.pump();
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(milliseconds: 300)),
      );
      for (var i = 0; i < 6; i++) {
        await tester.pump(const Duration(milliseconds: 100));
        await tester.runAsync(
          () => Future<void>.delayed(const Duration(milliseconds: 100)),
        );
      }
      await tester.pump();
      expect(find.text('Une belle journée.'), findsOneWidget);
      expect(find.byTooltip('Lire à voix haute'), findsNothing);
      expect(find.byTooltip('Réglages de voix'), findsNothing);
      expect(find.text('Précédent'), findsOneWidget);
    } finally {
      api.close();
      root.deleteSync(recursive: true);
    }
  });
}
