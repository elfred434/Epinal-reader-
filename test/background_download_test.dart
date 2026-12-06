import 'dart:io';
import 'package:epinal_reader/background_download.dart';
import 'package:epinal_reader/novel_online.dart';
import 'package:epinal_reader/storage.dart';
import 'package:epubx/epubx.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class FakeApi extends NovelApi {
  final requested = <num>[];
  bool changed = false;
  int calls = 0;
  @override
  Future<(List<OnlineChapter>, bool)> chapters(
    String slug, {
    bool requireFresh = false,
  }) async {
    calls++;
    return (
      [
        const OnlineChapter(1, 'Un'),
        if (!changed || calls == 1) const OnlineChapter(2, 'Deux'),
      ],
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
    title: 'Le roman',
    author: 'Auteur',
    description: 'Texte',
    chapterCount: 2,
  );
  test('état persistant, reprise et résultat EPUB privé', () async {
    final root = await Directory.systemTemp.createTemp('epinal-job-');
    final api = FakeApi();
    try {
      final store = NovelJobStore(Directory('${root.path}/operations'));
      final job = novelToJob(novel, refresh: false, restart: false);
      await store.write(job);
      expect(OnlineNovel.fromJson((await store.read())!).title, novel.title);
      var cancel = false;
      await expectLater(
        runNovelJob(
          api: api,
          store: store,
          downloads: Directory('${root.path}/cache'),
          job: job,
          cancelled: () => cancel,
          progress: (d, t) {
            if (d == 1) cancel = true;
          },
        ),
        throwsFormatException,
      );
      expect(await store.resultFile.exists(), false);
      cancel = false;
      await runNovelJob(
        api: api,
        store: store,
        downloads: Directory('${root.path}/cache'),
        job: job,
        cancelled: () => cancel,
      );
      expect(api.requested, [1, 2]);
      expect(
        (await EpubReader.openBook(await store.resultFile.readAsBytes())).Title,
        novel.title,
      );
      expect(await Directory('${root.path}/books').exists(), false);
      await store.clear();
      expect(await store.read(), isNull);
      expect(await store.resultFile.exists(), false);
    } finally {
      api.close();
      await root.delete(recursive: true);
    }
  });
  test('une liste modifiée ne produit pas de résultat', () async {
    final root = await Directory.systemTemp.createTemp('epinal-job-change-');
    final api = FakeApi()..changed = true;
    try {
      final store = NovelJobStore(Directory('${root.path}/operations'));
      await expectLater(
        runNovelJob(
          api: api,
          store: store,
          downloads: Directory('${root.path}/cache'),
          job: novelToJob(novel, refresh: true, restart: false),
          cancelled: () => false,
        ),
        throwsFormatException,
      );
      expect(await store.resultFile.exists(), false);
    } finally {
      api.close();
      await root.delete(recursive: true);
    }
  });
  test('un EPUB prêt peut être importé sans effacer la bibliothèque', () async {
    SharedPreferences.setMockInitialValues({});
    final root = await Directory.systemTemp.createTemp('epinal-job-library-');
    try {
      final library = Library()
        ..dir = (Directory('${root.path}/books')..createSync())
        ..prefs = await SharedPreferences.getInstance();
      final store = NovelJobStore(Directory('${root.path}/novel-operations'));
      await store.write({
        ...novelToJob(novel, refresh: false, restart: false),
        'state': 'ready',
      });
      final bytes = buildOnlineEpub(
        novel,
        [const OnlineChapter(1, 'Un')],
        {
          1: ['Bonjour'],
        },
      );
      await store.resultFile.writeAsBytes(bytes);
      final created = await library.importFile(store.resultFile);
      await library.prefs.setString(
        'novelreader.book.${novel.slug}',
        created.id,
      );
      await store.clear();
      expect(library.novelReaderBooks, [created]);
      expect(await library.file(created).readAsBytes(), bytes);
    } finally {
      await root.delete(recursive: true);
    }
  });
}
