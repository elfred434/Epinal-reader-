import 'dart:convert';
import 'package:epinal_reader/novel_online.dart';
import 'package:epinal_reader/novel_progress.dart';
import 'package:epinal_reader/novel_text_export.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const novel = OnlineNovel(
    slug: 'un-roman',
    title: 'Mon roman',
    author: 'Auteur',
    description: '',
    chapterCount: 2,
  );
  test('les filtres sont transmis au service et validés', () async {
    Uri? seen;
    final api = NovelApi(
      client: MockClient((r) async {
        seen = r.url;
        return http.Response(
          '{"novels":[],"hasMore":false}',
          200,
          headers: {'content-type': 'application/json'},
        );
      }),
    );
    await api.browse(
      page: 2,
      search: 'histoire',
      genre: 'arts-martiaux',
      status: 'ONGOING',
      sort: 'rating',
    );
    expect(seen!.queryParameters, containsPair('genre', 'arts-martiaux'));
    expect(seen!.queryParameters, containsPair('status', 'ONGOING'));
    expect(seen!.queryParameters, containsPair('sort', 'rating'));
    expect(seen!.queryParameters, containsPair('order', 'desc'));
    await expectLater(api.browse(genre: '../attaque'), throwsFormatException);
  });
  test(
    'progression, catégorie et sauvegarde sont fusionnées sans toucher aux livres',
    () async {
      SharedPreferences.setMockInitialValues({'library.v2': '["préservée"]'});
      final prefs = await SharedPreferences.getInstance();
      final progress = NovelProgress(prefs);
      await progress.saveCategory(novel, 'favorite');
      await progress.setRead(novel, const OnlineChapter(1.1, 'Un'), true);
      expect(progress.isRead(novel.slug, 1.1), isTrue);
      expect(progress.history.single['chapter'], 'Un');
      expect(progress.saved.single.title, 'Mon roman');
      final backup = NovelBackup.encode(prefs);
      await progress.setRead(novel, const OnlineChapter(1.2, 'Deux'), true);
      await NovelBackup.restore(prefs, backup);
      expect(progress.read(novel.slug), containsAll(['1.1', '1.2']));
      expect(progress.history.length, 2);
      expect(prefs.getString('library.v2'), '["préservée"]');
      expect(progress.category(novel.slug), 'favorite');
      await progress.setRead(novel, const OnlineChapter(1.1, 'Un'), false);
      expect(progress.isRead(novel.slug, 1.1), isFalse);
    },
  );
  test('restaure une sauvegarde Web et refuse les données invalides', () async {
    SharedPreferences.setMockInitialValues({});
    final prefs = await SharedPreferences.getInstance();
    await NovelBackup.restore(
      prefs,
      jsonEncode({
        'novels': [
          {
            'slug': 'un-roman',
            'title': 'Mon roman',
            'author': 'Auteur',
            'totalChapters': 3,
            'lastReadChapter': 1.1,
            'lastReadAt': 10,
          },
        ],
        'categories': {'un-roman': 'reading'},
      }),
    );
    final p = NovelProgress(prefs);
    expect(p.saved.single.title, 'Mon roman');
    expect(p.isRead('un-roman', 1.1), isTrue);
    expect(p.category('un-roman'), 'reading');
    final before = NovelBackup.encode(prefs);
    await expectLater(
      NovelBackup.restore(
        prefs,
        jsonEncode({
          'format': 'epinal-novelreader-1',
          'categories': {'../../danger': 'favorite'},
        }),
      ),
      throwsFormatException,
    );
    expect(NovelBackup.encode(prefs), before);
  });
  test(
    'export TXT utilise le livre local dans le bon ordre, décimaux inclus',
    () {
      final epub = buildOnlineEpub(
        novel,
        [const OnlineChapter(1.2, 'Deux'), const OnlineChapter(1.1, 'Un')],
        {
          1.1: ['Première <em>phrase</em>.'],
          1.2: ['Deuxième phrase.'],
        },
      );
      final text = utf8.decode(novelEpubToText(epub));
      expect(text, contains('Première phrase.'));
      expect(text.indexOf('Première'), lessThan(text.indexOf('Deuxième')));
    },
  );
  test('lecture locale d’un chapitre décimal et note de l’auteur', () async {
    final epub = buildOnlineEpub(
      novel,
      [const OnlineChapter(1.1, 'Un')],
      {
        1.1: ['Texte <em>local</em>.'],
      },
    );
    expect(
      readLocalNovelChapter((epub, 1.1))!.single,
      contains('<em>local</em>'),
    );
    expect(readLocalNovelChapter((epub, 1.2)), isNull);
    final api = NovelApi(
      client: MockClient(
        (_) async => http.Response(
          jsonEncode({
            'paragraphs': [
              {'content': 'Texte'},
            ],
            'authorNote': 'Merci !',
          }),
          200,
          headers: {'content-type': 'application/json'},
        ),
      ),
    );
    final (items, _) = await api.content('un-roman', 1.1);
    expect(items.last, contains('Merci !'));
  });
}
