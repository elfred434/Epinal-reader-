import 'dart:convert';
import 'dart:io';
import 'package:archive/archive.dart';
import 'package:epinal_reader/book_update.dart';
import 'package:epinal_reader/novel_online.dart';
import 'package:epinal_reader/storage.dart';
import 'package:epubx/epubx.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

class CountingApi extends NovelApi {
  final List<num> requested = [];
  int listCalls = 0;
  bool changeList = false;
  @override
  Future<(List<OnlineChapter>, bool)> chapters(
    String slug, {
    bool requireFresh = false,
  }) async {
    listCalls++;
    if (changeList && listCalls >= 2)
      return (
        [
          const OnlineChapter(1, 'Un'),
          const OnlineChapter(2, 'Deux'),
          const OnlineChapter(3, 'Trois'),
        ],
        false,
      );
    return (
      [const OnlineChapter(1, 'Un'), const OnlineChapter(2, 'Deux')],
      false,
    );
  }

  @override
  Future<(List<String>, bool)> content(
    String slug,
    num number, {
    bool requireFresh = false,
  }) async {
    requested.add(number);
    return (['Texte $number'], false);
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const novel = OnlineNovel(
    slug: 'mon-roman',
    title: 'Le roman & moi',
    author: 'Auteur',
    description: '',
    chapterCount: 2,
  );
  const one = OnlineChapter(0, 'Chapitre 0');
  const two = OnlineChapter(2, 'Chapitre 2');
  test(
    'API: recherche, pagination, réponses périmées et URL contrôlées',
    () async {
      final uris = <Uri>[];
      final client = MockClient((req) async {
        uris.add(req.url);
        return http.Response(
          jsonEncode({
            'novels': [
              {
                'slug': 'mon-roman',
                'title': 'Livre',
                'author': 'A',
                'description': '',
                'chapterCount': 2,
              },
            ],
            'hasMore': true,
          }),
          200,
          headers: {'content-type': 'application/json', 'x-nr-degraded': '1'},
        );
      });
      final api = NovelApi(client: client);
      final (novels, more, stale) = await api.browse(
        page: 2,
        search: 'histoire',
      );
      expect(novels.single.title, 'Livre');
      expect(more, isTrue);
      expect(stale, isTrue);
      expect(uris.single.host, 'novel-readers-web.vercel.app');
      expect(uris.single.queryParameters['page'], '2');
      expect(() => NovelApi.validSlug('../admin'), throwsFormatException);
      await expectLater(api.chapters('../admin'), throwsFormatException);
    },
  );
  test('API: refuse cache partiel et doublons avant génération', () async {
    final staleApi = NovelApi(
      client: MockClient(
        (_) async => http.Response(
          '[]',
          200,
          headers: {'content-type': 'application/json', 'x-nr-degraded': '1'},
        ),
      ),
    );
    await expectLater(
      staleApi.chapters('mon-roman', requireFresh: true),
      throwsFormatException,
    );
    final dupApi = NovelApi(
      client: MockClient(
        (_) async => http.Response(
          '[{"chapterNumber":1,"title":"A"},{"chapterNumber":1,"title":"B"}]',
          200,
          headers: {'content-type': 'application/json'},
        ),
      ),
    );
    await expectLater(dupApi.chapters('mon-roman'), throwsFormatException);
    final htmlApi = NovelApi(
      client: MockClient(
        (_) async => http.Response(
          '<h1>maintenance</h1>',
          200,
          headers: {'content-type': 'text/html'},
        ),
      ),
    );
    await expectLater(htmlApi.chapters('mon-roman'), throwsFormatException);
  });
  test('EPUB: numéro stable, texte assaini et parser Épinal', () async {
    final old = buildOnlineEpub(
      novel,
      [one],
      {
        0: ['Bonjour <em>ami</em><script>evil()</script> &amp; à tous.'],
      },
    );
    final archive = ZipDecoder().decodeBytes(old, verify: true);
    expect(archive.files.first.name, 'mimetype');
    final doc = utf8.decode(
      archive.findFile('OEBPS/chapter-0.xhtml')!.content as List<int>,
    );
    expect(doc, contains('<em>ami</em>'));
    expect(doc, isNot(contains('evil()')));
    expect(doc, contains('&amp;'));
    expect((await EpubReader.openBook(old)).Title, 'Le roman & moi');
    final updated = buildOnlineEpub(
      novel,
      [one, two],
      {
        0: ['Bonjour <em>ami</em><script>evil()</script> &amp; à tous.'],
        2: ['Une nouvelle section.'],
      },
    );
    final comparison = compareEditions([old, updated]);
    expect(comparison.added, ['Chapitre 2']);
    expect(comparison.conflicts, isEmpty);
    final merged = buildUpdatedEdition(
      EditionBuildInput(old, updated, comparison, {}),
    );
    expect((await EpubReader.openBook(merged)).Title, 'Le roman & moi');
    final modified = buildOnlineEpub(
      novel,
      [one, two],
      {
        0: ['Correction'],
        2: ['Une nouvelle section.'],
      },
    );
    final conflict = compareEditions([old, modified]);
    expect(conflict.conflicts.single.path, 'OEBPS/chapter-0.xhtml');
    expect(conflict.conflicts.single.oldExcerpt, contains('Bonjour'));
    expect(
      () => buildOnlineEpub(
        novel,
        [one, two],
        {
          0: ['A'],
        },
      ),
      throwsFormatException,
    );
  });
  test(
    'reprise du téléchargement et bibliothèque restent indépendants',
    () async {
      SharedPreferences.setMockInitialValues({});
      final dir = await Directory.systemTemp.createTemp('epinal-novel-test-');
      try {
        final cache = OnlineDownloadCache(Directory('${dir.path}/pending'));
        await cache.prepare(novel.slug, [one, two], refresh: false);
        await cache.save(novel.slug, 0, ['Chapitre déjà téléchargé']);
        await cache.prepare(novel.slug, [one, two], refresh: false);
        expect(await cache.read(novel.slug, 0), ['Chapitre déjà téléchargé']);
        await cache.prepare(novel.slug, [one, two], refresh: true);
        expect(await cache.read(novel.slug, 0), isNull);
        final epub = buildOnlineEpub(
          novel,
          [one, two],
          {
            0: ['Ancien texte'],
            2: ['Deuxième chapitre'],
          },
        );
        final source = File('${dir.path}/download.epub')
          ..writeAsBytesSync(epub);
        final books = Directory('${dir.path}/books')..createSync();
        final library = Library()
          ..dir = books
          ..prefs = await SharedPreferences.getInstance();
        final book = await library.importFile(source);
        expect(book.title, novel.title);
        expect(await library.file(book).readAsBytes(), epub);
        await source.delete();
        await cache.clear(novel.slug);
        expect(await library.file(book).exists(), isTrue);
      } finally {
        await dir.delete(recursive: true);
      }
    },
  );
  test('la reprise ne retélécharge pas les chapitres déjà reçus', () async {
    final dir = await Directory.systemTemp.createTemp('epinal-online-resume-');
    final api = CountingApi();
    try {
      final cache = OnlineDownloadCache(dir);
      final downloader = OnlineNovelDownloader(api, cache);
      var stop = false;
      await expectLater(
        downloader.collect(
          'roman',
          refresh: false,
          cancelled: () => stop,
          onProgress: (done, total) {
            if (done == 1) stop = true;
          },
        ),
        throwsFormatException,
      );
      expect(api.requested, [1]);
      stop = false;
      final (chapters, contents) = await downloader.collect(
        'roman',
        refresh: false,
        cancelled: () => stop,
      );
      expect(chapters.length, 2);
      expect(contents[1], ['Texte 1']);
      expect(api.requested, [1, 2]);
      await cache.clear('roman');
      final updated = await downloader.collect(
        'roman',
        refresh: true,
        cancelled: () => false,
      );
      expect(updated.$2.length, 2);
      expect(api.requested, [1, 2, 1, 2]);
    } finally {
      api.close();
      await dir.delete(recursive: true);
    }
  });
  test(
    'une liste modifiée pendant le téléchargement refuse le résultat',
    () async {
      final dir = await Directory.systemTemp.createTemp(
        'epinal-online-changing-',
      );
      final api = CountingApi()..changeList = true;
      try {
        await expectLater(
          OnlineNovelDownloader(
            api,
            OnlineDownloadCache(dir),
          ).collect('roman', refresh: false, cancelled: () => false),
          throwsFormatException,
        );
      } finally {
        api.close();
        await dir.delete(recursive: true);
      }
    },
  );
  test('chapitres décimaux : API, cache, EPUB et comparaison', () async {
    final urls = <String>[];
    final api = NovelApi(
      client: MockClient((req) async {
        urls.add(req.url.path);
        if (req.url.path.endsWith('/chapters'))
          return http.Response(
            '[{"chapterNumber":1.2,"title":"Un deux"},{"chapterNumber":0,"title":"Prologue"},{"chapterNumber":1.1,"title":"Un un"},{"chapterNumber":2.0,"title":"Deux"}]',
            200,
            headers: {'content-type': 'application/json'},
          );
        return http.Response(
          '{"paragraphs":[{"content":"Texte"}]}',
          200,
          headers: {'content-type': 'application/json'},
        );
      }),
    );
    final dir = await Directory.systemTemp.createTemp('epinal-decimal-');
    try {
      final cache = OnlineDownloadCache(dir);
      final (chapters, contents) = await OnlineNovelDownloader(api, cache)
          .collect(
            'possibility-of-change',
            refresh: false,
            cancelled: () => false,
          );
      expect(chapters.map((c) => c.number).toList(), [0, 1.1, 1.2, 2]);
      expect(urls, contains('/api/chapters/possibility-of-change/chapter-1.1'));
      expect(urls, contains('/api/chapters/possibility-of-change/chapter-2'));
      expect(await cache.read('possibility-of-change', 1.1), ['Texte']);
      final epub = buildOnlineEpub(novel, chapters, contents);
      expect((await EpubReader.openBook(epub)).Title, novel.title);
      final archive = ZipDecoder().decodeBytes(epub, verify: true);
      expect(archive.findFile('OEBPS/chapter-1.1.xhtml'), isNotNull);
      final modified = Map<num, List<String>>.from(contents)
        ..[1.1] = ['Corrigé'];
      final comparison = compareEditions([
        epub,
        buildOnlineEpub(novel, chapters, modified),
      ]);
      expect(comparison.conflicts.single.path, 'OEBPS/chapter-1.1.xhtml');
    } finally {
      await dir.delete(recursive: true);
    }
  });
  test('couvertures : extraction et origine autorisée', () {
    const cover = 'https://novelfrance.fr/uploads/covers/example.webp';
    expect(
      OnlineNovel.fromJson({
        'slug': 'roman',
        'title': 'Roman',
        'coverImageUrl': cover,
      }).coverUrl,
      cover,
    );
    expect(validCoverUrl('https://evil.test/uploads/covers/a.webp'), isNull);
    expect(
      validCoverUrl('http://novelfrance.fr/uploads/covers/a.webp'),
      isNull,
    );
    expect(validCoverUrl('https://novelfrance.fr/other/a.webp'), isNull);
  });
}
