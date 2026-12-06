import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:epinal_reader/novel_online.dart';
import 'package:epinal_reader/storage.dart';
import 'package:epubx/epubx.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class ParallelApi extends NovelApi {
  int active = 0, maxActive = 0, count = 0;
  final gate = Completer<void>();
  final reached = Completer<void>();
  final calls = <num>[];
  bool failOne = false;
  @override
  Future<(List<OnlineChapter>, bool)> chapters(
    String slug, {
    bool requireFresh = false,
  }) async => (
    List.generate(24, (i) => OnlineChapter(i + 1, 'Chapitre ${i + 1}')),
    false,
  );
  @override
  Future<(List<String>, bool)> content(
    String slug,
    num number, {
    bool requireFresh = false,
  }) async {
    active++;
    count++;
    calls.add(number);
    if (active > maxActive) maxActive = active;
    if (active == 12 && !reached.isCompleted) reached.complete();
    try {
      await gate.future;
      if (failOne && number == 1)
        throw const FormatException('Trop de requêtes.');
      return (['Texte $number'], false);
    } finally {
      active--;
    }
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const novel = OnlineNovel(
    slug: 'le-roman',
    title: 'Un roman',
    author: 'Auteur',
    description: 'Un résumé',
    chapterCount: 24,
  );
  test('ajout de métadonnées sans chapitres puis finalisation sûre', () async {
    SharedPreferences.setMockInitialValues({});
    final root = await Directory.systemTemp.createTemp('epinal-pending-');
    try {
      final prefs = await SharedPreferences.getInstance();
      final dir = Directory('${root.path}/books')..createSync();
      final library = Library()
        ..dir = dir
        ..prefs = prefs;
      final other = Book(id: 'other', title: 'Autre', author: 'Auteur');
      final original = [1, 2, 3, 4];
      await library.file(other).writeAsBytes(original);
      library.books.add(other);
      final book = await library.addOnlineNovel(novel);
      expect(library.onlineBook(novel.slug), same(book));
      expect(library.novelReaderBooks, [book]);
      expect(book.onlinePending, true);
      expect(await library.file(book).exists(), false);
      expect(await library.addOnlineNovel(novel), same(book));
      final saved = (jsonDecode(prefs.getString('library.v2')!) as List)
          .map((x) => Book.fromJson(Map<String, dynamic>.from(x)))
          .toList();
      final reopened = saved.firstWhere((x) => x.onlineSlug == novel.slug);
      expect(reopened.onlinePending, true);
      expect(reopened.onlineDescription, novel.description);
      book.categories = ['Favoris'];
      final source = File('${root.path}/result.epub');
      await source.writeAsBytes(
        buildOnlineEpub(
          novel,
          [const OnlineChapter(1, 'Un')],
          {
            1: ['Premier chapitre'],
          },
        ),
      );
      await library.file(book).writeAsBytes([9, 8, 7]);
      await expectLater(
        library.completePendingNovel(book, novel.slug, source),
        throwsFormatException,
      );
      expect(await library.file(book).readAsBytes(), [9, 8, 7]);
      await library.file(book).delete();
      await library.completePendingNovel(book, novel.slug, source);
      expect(book.onlinePending, false);
      expect(book.categories, ['Favoris']);
      expect(
        (await EpubReader.openBook(
          await library.file(book).readAsBytes(),
        )).Title,
        novel.title,
      );
      expect(await library.file(other).readAsBytes(), original);
      expect(
        Book.fromJson(
          jsonDecode(prefs.getString('library.v2')!)[0],
        ).onlinePending,
        false,
      );
    } finally {
      await root.delete(recursive: true);
    }
  });
  test('douze requêtes de chapitre simultanées au maximum', () async {
    final root = await Directory.systemTemp.createTemp('epinal-parallel-');
    final api = ParallelApi();
    try {
      final future = OnlineNovelDownloader(
        api,
        OnlineDownloadCache(root),
        maxParallel: 12,
      ).collect(novel.slug, refresh: false, cancelled: () => false);
      await api.reached.future.timeout(const Duration(seconds: 5));
      expect(api.active, 12);
      api.gate.complete();
      final (chapters, content) = await future;
      expect(api.maxActive, 12);
      expect(api.count, 24);
      expect(
        chapters.map((c) => c.number).toList(),
        List.generate(24, (i) => i + 1),
      );
      expect(content.length, 24);
      final epub = buildOnlineEpub(novel, chapters, content);
      expect((await EpubReader.openBook(epub)).Title, novel.title);
    } finally {
      if (!api.gate.isCompleted) api.gate.complete();
      api.close();
      await root.delete(recursive: true);
    }
  });
  test(
    'erreur en parallèle conserve le cache sans produire un livre partiel',
    () async {
      final root = await Directory.systemTemp.createTemp(
        'epinal-parallel-error-',
      );
      final api = ParallelApi()..failOne = true;
      try {
        final cache = OnlineDownloadCache(root);
        final future = OnlineNovelDownloader(
          api,
          cache,
          maxParallel: 12,
        ).collect(novel.slug, refresh: false, cancelled: () => false);
        await api.reached.future.timeout(const Duration(seconds: 5));
        api.gate.complete();
        await expectLater(future, throwsFormatException);
        expect(await cache.pendingCount(novel.slug), greaterThan(0));
        api.failOne = false;
        final resumed = await OnlineNovelDownloader(
          api,
          cache,
          maxParallel: 12,
        ).collect(novel.slug, refresh: false, cancelled: () => false);
        expect(resumed.$2.length, 24);
        expect(api.calls.where((n) => n == 2).length, 1);
      } finally {
        if (!api.gate.isCompleted) api.gate.complete();
        api.close();
        await root.delete(recursive: true);
      }
    },
  );
}
