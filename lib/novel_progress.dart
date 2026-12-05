import 'dart:convert';
import 'package:shared_preferences/shared_preferences.dart';
import 'novel_online.dart';

/// Local progress is deliberately separate from EPUB positions and web data.
class NovelProgress {
  NovelProgress(this.prefs);
  final SharedPreferences prefs;
  static const historyKey = 'novelreader.history.v1';
  String _readKey(String slug) =>
      'novelreader.read.${NovelApi.validSlug(slug)}';
  String _categoryKey(String slug) =>
      'novelreader.category.${NovelApi.validSlug(slug)}';
  Set<String> read(String slug) =>
      (prefs.getStringList(_readKey(slug)) ?? []).toSet();
  bool isRead(String slug, num number) => read(slug).contains('$number');
  String category(String slug) => prefs.getString(_categoryKey(slug)) ?? '';
  Future<void> setCategory(String slug, String value) async {
    if (!{'', 'favorite', 'reading', 'plan', 'finished'}.contains(value))
      throw const FormatException('Catégorie invalide.');
    await prefs.setString(_categoryKey(slug), value);
  }

  static const savedKey = 'novelreader.saved.v1';
  List<OnlineNovel> get saved {
    try {
      final data = jsonDecode(prefs.getString(savedKey) ?? '[]');
      if (data is! List) return [];
      final result = <OnlineNovel>[];
      for (final x in data.take(5000)) {
        try {
          result.add(OnlineNovel.fromJson(x));
        } catch (_) {}
      }
      return result;
    } catch (_) {
      return [];
    }
  }

  Future<void> saveCategory(OnlineNovel novel, String value) async {
    if (!NovelBackup.categories.contains(value))
      throw const FormatException('Catégorie invalide.');
    final novels = saved.where((n) => n.slug != novel.slug).toList();
    if (value.isNotEmpty) novels.insert(0, novel);
    await prefs.setString(
      savedKey,
      jsonEncode(
        novels
            .map(
              (n) => {
                'slug': n.slug,
                'title': n.title,
                'author': n.author,
                'description': n.description,
                'chapterCount': n.chapterCount,
                'coverImageUrl': n.coverUrl,
                'status': n.status,
                'genres': n.genres,
                'rating': n.rating,
              },
            )
            .toList(),
      ),
    );
    await setCategory(novel.slug, value);
  }

  List<Map<String, dynamic>> get history {
    try {
      final v = jsonDecode(prefs.getString(historyKey) ?? '[]');
      if (v is! List) return [];
      return v
          .whereType<Map>()
          .map((x) => Map<String, dynamic>.from(x))
          .where(
            (x) =>
                x['slug'] is String &&
                x['number'] is num &&
                x['title'] is String &&
                x['chapter'] is String,
          )
          .toList();
    } catch (_) {
      return [];
    }
  }

  Future<void> setRead(
    OnlineNovel novel,
    OnlineChapter chapter,
    bool value,
  ) async {
    final entries = read(novel.slug);
    if (value) {
      entries.add('${chapter.number}');
    } else {
      entries.remove('${chapter.number}');
    }
    await prefs.setStringList(_readKey(novel.slug), entries.toList());
    final items = history
        .where(
          (e) => !(e['slug'] == novel.slug && e['number'] == chapter.number),
        )
        .toList();
    if (value)
      items.insert(0, {
        'slug': novel.slug,
        'title': novel.title,
        'author': novel.author,
        'cover': novel.coverUrl,
        'number': chapter.number,
        'chapter': chapter.title,
        'readAt': DateTime.now().millisecondsSinceEpoch,
      });
    await prefs.setString(historyKey, jsonEncode(items.take(1000).toList()));
  }
}

/// A portable metadata backup; it deliberately does not contain EPUB files.
class NovelBackup {
  static const categories = {'', 'favorite', 'reading', 'plan', 'finished'};
  static String encode(SharedPreferences prefs) {
    final reads = <String, List<String>>{}, cats = <String, String>{};
    for (final key in prefs.getKeys()) {
      if (key.startsWith('novelreader.read.')) {
        final slug = key.substring('novelreader.read.'.length);
        try {
          NovelApi.validSlug(slug);
          reads[slug] = prefs.getStringList(key) ?? [];
        } catch (_) {}
      } else if (key.startsWith('novelreader.category.')) {
        final slug = key.substring('novelreader.category.'.length);
        try {
          NovelApi.validSlug(slug);
          final value = prefs.getString(key) ?? '';
          if (categories.contains(value)) cats[slug] = value;
        } catch (_) {}
      }
    }
    return jsonEncode({
      'format': 'epinal-novelreader-1',
      'history': NovelProgress(prefs).history,
      'novels': NovelProgress(prefs).saved
          .map(
            (n) => {
              'slug': n.slug,
              'title': n.title,
              'author': n.author,
              'description': n.description,
              'chapterCount': n.chapterCount,
              'cover': n.coverUrl,
            },
          )
          .toList(),
      'read': reads,
      'categories': cats,
    });
  }

  /// Validate the entire input before writing. Imported data is merged, never
  /// deleting books or existing marks. Also accepts NovelReader Web backups.
  static Future<void> restore(SharedPreferences prefs, String source) async {
    if (utf8.encode(source).length > 2 * 1024 * 1024)
      throw const FormatException('Sauvegarde trop volumineuse.');
    final data = jsonDecode(source);
    if (data is! Map ||
        (data['format'] != 'epinal-novelreader-1' && data['novels'] is! List))
      throw const FormatException('Sauvegarde non reconnue.');
    final cats = <String, String>{}, reads = <String, Set<String>>{};
    final rawCats = data['categories'];
    if (rawCats != null && rawCats is! Map)
      throw const FormatException('Catégories invalides.');
    for (final entry in (rawCats as Map? ?? {}).entries) {
      if (entry.key is! String ||
          entry.value is! String ||
          !categories.contains(entry.value))
        throw const FormatException('Catégorie invalide.');
      final slug = NovelApi.validSlug(entry.key as String);
      cats[slug] = entry.value as String;
    }
    final rawReads = data['read'];
    if (rawReads != null && rawReads is! Map)
      throw const FormatException('Progression invalide.');
    for (final entry in (rawReads as Map? ?? {}).entries) {
      if (entry.key is! String || entry.value is! List)
        throw const FormatException('Progression invalide.');
      final slug = NovelApi.validSlug(entry.key as String);
      final values = entry.value as List;
      if (values.length > 4900 ||
          values.any(
            (v) =>
                v is! String ||
                !RegExp(r'^\d{1,8}(?:\.\d{1,10})?$').hasMatch(v),
          ))
        throw const FormatException('Chapitre invalide.');
      reads[slug] = values.cast<String>().toSet();
    }
    final newHistory = <Map<String, dynamic>>[];
    final rawHistory = data['history'];
    if (rawHistory != null && rawHistory is! List)
      throw const FormatException('Historique invalide.');
    for (final item in (rawHistory as List? ?? [])) {
      if (item is! Map ||
          item['slug'] is! String ||
          item['number'] is! num ||
          item['title'] is! String ||
          item['chapter'] is! String)
        throw const FormatException('Historique invalide.');
      final slug = NovelApi.validSlug(item['slug'] as String);
      final number = item['number'] as num;
      if (!number.isFinite ||
          number < 0 ||
          number > 10000000 ||
          !RegExp(r'^\d+(?:\.\d+)?$').hasMatch('$number'))
        throw const FormatException('Chapitre invalide.');
      if ((item['title'] as String).length > 300 ||
          (item['chapter'] as String).length > 500)
        throw const FormatException('Texte trop long.');
      newHistory.add({
        'slug': slug,
        'number': number,
        'title': item['title'],
        'chapter': item['chapter'],
        'author': item['author'] is String
            ? (item['author'] as String).substring(
                0,
                (item['author'] as String).length.clamp(0, 300),
              )
            : '',
        'cover': item['cover'] is String
            ? validCoverUrl(item['cover'] as String)?.toString() ?? ''
            : '',
        'readAt': item['readAt'] is int ? item['readAt'] : 0,
      });
    }
    final rawNovels = data['novels'];
    if (rawNovels != null && rawNovels is! List)
      throw const FormatException('Liste de romans invalide.');
    final savedNovels = <OnlineNovel>[];
    for (final entry in (rawNovels as List? ?? [])) {
      if (entry is! Map ||
          entry['slug'] is! String ||
          entry['title'] is! String ||
          (entry['title'] as String).length > 300)
        throw const FormatException('Roman invalide.');
      final novel = OnlineNovel.fromJson({
        'slug': entry['slug'],
        'title': entry['title'],
        'author': entry['author'],
        'description': entry['description'],
        'coverImageUrl': entry['cover'],
        'chapterCount': entry['chapterCount'] ?? entry['totalChapters'],
      });
      savedNovels.add(novel);
      final last = entry['lastReadChapter'];
      if (last is num &&
          last.isFinite &&
          last >= 0 &&
          last <= 10000000 &&
          RegExp(r'^\d+(?:\.\d+)?$').hasMatch('$last')) {
        reads.putIfAbsent(novel.slug, () => <String>{}).add('$last');
        newHistory.add({
          'slug': novel.slug,
          'number': last,
          'title': novel.title,
          'chapter': 'Chapitre $last',
          'author': novel.author,
          'cover': novel.coverUrl,
          'readAt': entry['lastReadAt'] is int ? entry['lastReadAt'] : 0,
        });
      }
    }
    if (savedNovels.length > 5000)
      throw const FormatException('Trop de romans.');
    if (cats.length > 5000 || reads.length > 5000 || newHistory.length > 1000)
      throw const FormatException('Sauvegarde trop volumineuse.');
    for (final item in cats.entries) {
      if (!prefs.containsKey('novelreader.category.${item.key}'))
        await prefs.setString('novelreader.category.${item.key}', item.value);
    }
    for (final item in reads.entries) {
      final k = 'novelreader.read.${item.key}';
      await prefs.setStringList(
        k,
        {...prefs.getStringList(k) ?? <String>[], ...item.value}.toList(),
      );
    }
    final progress = NovelProgress(prefs);
    final combined = progress.saved;
    final savedSlugs = combined.map((n) => n.slug).toSet();
    for (final n in savedNovels) {
      if (savedSlugs.add(n.slug)) combined.add(n);
    }
    await prefs.setString(
      NovelProgress.savedKey,
      jsonEncode(
        combined
            .map(
              (n) => {
                'slug': n.slug,
                'title': n.title,
                'author': n.author,
                'description': n.description,
                'chapterCount': n.chapterCount,
                'coverImageUrl': n.coverUrl,
              },
            )
            .toList(),
      ),
    );
    final existing = NovelProgress(prefs).history;
    final seen = existing.map((x) => '${x['slug']}:${x['number']}').toSet();
    for (final e in newHistory) {
      if (seen.add('${e['slug']}:${e['number']}')) existing.add(e);
    }
    existing.sort(
      (a, b) =>
          ((b['readAt'] as int?) ?? 0).compareTo((a['readAt'] as int?) ?? 0),
    );
    await prefs.setString(
      NovelProgress.historyKey,
      jsonEncode(existing.take(1000).toList()),
    );
  }
}
