import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:archive/archive.dart';
import 'package:crypto/crypto.dart';
import 'package:html/dom.dart' as dom;
import 'package:html/parser.dart' as html;
import 'package:http/http.dart' as http;

/// A transient network or server error. Downloads may safely retry it;
/// invalid content and permanent responses remain fatal.
class NovelTemporaryException extends FormatException {
  const NovelTemporaryException(
    super.message, {
    this.retryAfter = Duration.zero,
  });
  final Duration retryAfter;
}

/// Read-only client for the explicitly configured NovelReader deployment.
class NovelApi {
  NovelApi({http.Client? client})
    : _client = client ?? http.Client(),
      _ownsClient = client == null;
  static const origin = 'https://novel-readers-web.vercel.app';
  final http.Client _client;
  final bool _ownsClient;
  void close() {
    if (_ownsClient) _client.close();
  }

  static String validSlug(String value) {
    if (value.length > 160 ||
        !RegExp(r'^[a-z0-9]+(?:-[a-z0-9]+)*$').hasMatch(value)) {
      throw const FormatException('Identifiant de roman invalide.');
    }
    return value;
  }

  Future<(dynamic, bool)> _get(
    String path, {
    Map<String, String>? query,
    bool requireFresh = false,
  }) async {
    try {
      final uri = Uri.parse('$origin$path').replace(queryParameters: query);
      final request = http.Request('GET', uri)..followRedirects = false;
      request.headers['Accept'] = 'application/json';
      final response = await _client
          .send(request)
          .timeout(const Duration(seconds: 25));
      if (response.statusCode == 429) {
        final seconds =
            int.tryParse(response.headers['retry-after'] ?? '') ?? 60;
        throw NovelTemporaryException(
          'Le service limite les requêtes.',
          retryAfter: Duration(seconds: seconds.clamp(1, 300)),
        );
      }
      if (response.statusCode == 408 || response.statusCode >= 500) {
        throw NovelTemporaryException(
          'Service temporairement indisponible (${response.statusCode}).',
        );
      }
      if (response.statusCode != 200) {
        throw FormatException(
          'Service de romans indisponible (${response.statusCode}).',
        );
      }
      if (response.headers['content-type']?.toLowerCase().contains(
            'application/json',
          ) !=
          true) {
        throw const FormatException('Réponse du service de romans illisible.');
      }
      final stale =
          response.headers['x-nr-degraded'] == '1' ||
          response.headers['x-nr-partial'] == '1';
      if (requireFresh && stale)
        throw const NovelTemporaryException(
          'Données partielles ou périmées : aucun livre n’a été modifié. Réessayez plus tard.',
        );
      final bytes = BytesBuilder(copy: false);
      var length = 0;
      await for (final chunk in response.stream.timeout(
        const Duration(seconds: 30),
      )) {
        length += chunk.length;
        if (length > 8 * 1024 * 1024)
          throw const FormatException('Réponse trop volumineuse.');
        bytes.add(chunk);
      }
      return (jsonDecode(utf8.decode(bytes.takeBytes())), stale);
    } on SocketException {
      throw const NovelTemporaryException('Connexion réseau indisponible.');
    } on TimeoutException {
      throw const NovelTemporaryException('Connexion réseau trop lente.');
    } on http.ClientException {
      throw const NovelTemporaryException('Connexion réseau interrompue.');
    } on IOException {
      throw const NovelTemporaryException('Connexion réseau interrompue.');
    }
  }

  Future<Uint8List?> cover(String value) async {
    final uri = validCoverUrl(value);
    if (uri == null) return null;
    final request = http.Request('GET', uri)..followRedirects = false;
    final response = await _client
        .send(request)
        .timeout(const Duration(seconds: 20));
    if (response.statusCode != 200 ||
        !(response.headers['content-type'] ?? '').toLowerCase().startsWith(
          'image/',
        ))
      return null;
    final data = BytesBuilder(copy: false);
    var size = 0;
    await for (final chunk in response.stream.timeout(
      const Duration(seconds: 30),
    )) {
      size += chunk.length;
      if (size > 12 * 1024 * 1024)
        throw const FormatException('Couverture trop volumineuse.');
      data.add(chunk);
    }
    return size == 0 ? null : data.takeBytes();
  }

  Future<(List<OnlineNovel>, bool, bool)> browse({
    int page = 1,
    String search = '',
    String genre = '',
    String status = '',
    String sort = '',
  }) async {
    if (page < 1 ||
        page > 10000 ||
        search.length > 80 ||
        (genre.isNotEmpty && !RegExp(r'^[a-z0-9-]{1,80}$').hasMatch(genre)) ||
        !{'', 'ONGOING', 'COMPLETED'}.contains(status) ||
        !{'', 'popular', 'rating'}.contains(sort))
      throw const FormatException('Recherche invalide.');
    final (data, stale) = await _get(
      '/api/novels',
      query: {
        'page': '$page',
        'limit': '20',
        if (search.trim().isNotEmpty) 'search': search.trim(),
        if (genre.isNotEmpty) 'genre': genre,
        if (status.isNotEmpty) 'status': status,
        if (sort.isNotEmpty) 'sort': sort,
        if (sort.isNotEmpty) 'order': 'desc',
      },
    );
    if (data is! Map || data['novels'] is! List)
      throw const FormatException('Catalogue invalide.');
    final novels = (data['novels'] as List)
        .map((e) => OnlineNovel.fromJson(e))
        .toList();
    return (novels, data['hasMore'] == true, stale);
  }

  Future<(List<OnlineChapter>, bool)> chapters(
    String slug, {
    bool requireFresh = false,
  }) async {
    final (data, stale) = await _get(
      '/api/novels/${validSlug(slug)}/chapters',
      requireFresh: requireFresh,
    );
    if (data is! List || data.length > 4900)
      throw const FormatException(
        'Liste de chapitres invalide ou trop longue.',
      );
    final chapters = data.map((e) => OnlineChapter.fromJson(e)).toList()
      ..sort((a, b) => a.number.compareTo(b.number));
    if (chapters.map((e) => e.number).toSet().length != chapters.length)
      throw const FormatException('Numéros de chapitres en double.');
    return (chapters, stale);
  }

  Future<(List<String>, bool)> content(
    String slug,
    num number, {
    bool requireFresh = false,
  }) async {
    if (!number.isFinite ||
        number < 0 ||
        number > 10000000 ||
        !RegExp(r'^\d+(?:\.\d+)?$').hasMatch(number.toString()))
      throw const FormatException('Numéro de chapitre invalide.');
    final (data, stale) = await _get(
      '/api/chapters/${validSlug(slug)}/chapter-$number',
      requireFresh: requireFresh,
    );
    if (data is! Map || data['paragraphs'] is! List)
      throw const FormatException('Chapitre illisible.');
    final paragraphs = (data['paragraphs'] as List).map((p) {
      if (p is! Map || p['content'] is! String)
        throw const FormatException('Paragraphe illisible.');
      return p['content'] as String;
    }).toList();
    final note = data['authorNote'];
    if (note is String && note.trim().isNotEmpty) {
      paragraphs.add('<strong>Note de l’auteur :</strong> $note');
    }
    return (paragraphs, stale);
  }
}

class OnlineNovel {
  const OnlineNovel({
    required this.slug,
    required this.title,
    required this.author,
    required this.description,
    required this.chapterCount,
    this.coverUrl = '',
    this.status = '',
    this.genres = const [],
    this.rating = 0,
  });
  final String slug, title, author, description, coverUrl;
  final int chapterCount;
  final String status;
  final List<String> genres;
  final num rating;
  factory OnlineNovel.fromJson(dynamic value) {
    if (value is! Map || value['slug'] is! String || value['title'] is! String)
      throw const FormatException('Roman invalide.');
    final slug = NovelApi.validSlug(value['slug'] as String);
    String field(String key, {int max = 4000}) {
      final x = value[key];
      return x is String ? x.substring(0, x.length.clamp(0, max)) : '';
    }

    final count = value['chapterCount'];
    return OnlineNovel(
      slug: slug,
      title: field('title', max: 300),
      author: field('author', max: 300),
      description: field('description', max: 10000),
      chapterCount: count is int && count >= 0 ? count : 0,
      status: field('status', max: 30),
      genres: value['genres'] is List
          ? (value['genres'] as List)
                .whereType<String>()
                .take(30)
                .map((s) => s.substring(0, s.length.clamp(0, 80)))
                .toList()
          : const [],
      rating: value['rating'] is num && (value['rating'] as num).isFinite
          ? value['rating'] as num
          : 0,
      coverUrl:
          validCoverUrl(field('coverImageUrl', max: 2000))?.toString() ?? '',
    );
  }
}

class OnlineChapter {
  const OnlineChapter(this.number, this.title);
  final num number;
  final String title;
  factory OnlineChapter.fromJson(dynamic value) {
    if (value is! Map ||
        value['chapterNumber'] is! num ||
        value['title'] is! String) {
      throw const FormatException('Chapitre invalide.');
    }
    final raw = value['chapterNumber'] as num;
    if (!raw.isFinite ||
        raw < 0 ||
        raw > 10000000 ||
        !RegExp(r'^\d+(?:\.\d+)?$').hasMatch(raw.toString())) {
      throw const FormatException('Numéro de chapitre invalide.');
    }
    final title = value['title'] as String;
    if (title.length > 500)
      throw const FormatException('Titre de chapitre trop long.');
    final number = raw == raw.truncateToDouble() ? raw.toInt() : raw;
    return OnlineChapter(number, title);
  }
}

/// Drop scripts/attributes/links and keep a small, EPUB-safe set of inline tags.
String safeChapterHtml(String source) {
  final fragment = html.parseFragment(source);
  const allowed = {'em', 'strong', 'b', 'i', 'u', 's', 'sup', 'sub'};
  const escape = HtmlEscape(HtmlEscapeMode.element);
  String render(dom.Node node) {
    if (node is dom.Text)
      return escape.convert(
        node.data.replaceAll(RegExp(r'[\x00-\x08\x0b\x0c\x0e-\x1f]'), ''),
      );
    if (node is! dom.Element) return '';
    final name = node.localName ?? '';
    if ({'script', 'style', 'iframe', 'object', 'svg', 'math'}.contains(name))
      return '';
    if (name == 'br') return '<br/>';
    final body = node.nodes.map(render).join();
    return allowed.contains(name) ? '<$name>$body</$name>' : body;
  }

  return fragment.nodes.map(render).join();
}

/// Stable identifiers and entry names let Épinal compare editions chapter by chapter.
Uint8List buildOnlineEpub(
  OnlineNovel novel,
  List<OnlineChapter> chapters,
  Map<num, List<String>> contents,
) {
  NovelApi.validSlug(novel.slug);
  if (chapters.isEmpty ||
      chapters.length > 4900 ||
      contents.length != chapters.length)
    throw const FormatException(
      'Livre incomplet ou trop long : création annulée.',
    );
  final sorted = [...chapters]..sort((a, b) => a.number.compareTo(b.number));
  if (sorted.map((e) => e.number).toSet().length != sorted.length ||
      sorted.any((c) => !contents.containsKey(c.number)))
    throw const FormatException('Livre incomplet : création annulée.');
  final esc = const HtmlEscape(HtmlEscapeMode.element);
  String clean(String s) =>
      esc.convert(s.replaceAll(RegExp(r'[\x00-\x08\x0b\x0c\x0e-\x1f]'), ''));
  final title = clean(novel.title), author = clean(novel.author);
  final archive = Archive();
  void add(String name, String text, {bool noCompress = false}) {
    final bytes = utf8.encode(text);
    archive.addFile(
      noCompress
          ? ArchiveFile.noCompress(name, bytes.length, bytes)
          : ArchiveFile(name, bytes.length, bytes),
    );
  }

  add('mimetype', 'application/epub+zip', noCompress: true);
  add(
    'META-INF/container.xml',
    '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',
  );
  final items = sorted
      .map(
        (c) =>
            '<item id="c${c.number}" href="chapter-${c.number}.xhtml" media-type="application/xhtml+xml"/>',
      )
      .join();
  final spine = sorted.map((c) => '<itemref idref="c${c.number}"/>').join();
  final id = 'urn:epinal:novelreader:${novel.slug}';
  add(
    'OEBPS/content.opf',
    '<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">$id</dc:identifier><dc:title>$title</dc:title><dc:creator>$author</dc:creator><dc:language>fr</dc:language></metadata><manifest><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>$items</manifest><spine toc="ncx">$spine</spine></package>',
  );
  var n = 0;
  final nav = sorted.map((c) {
    n++;
    return '<navPoint id="p${c.number}" playOrder="$n"><navLabel><text>${clean(c.title)}</text></navLabel><content src="chapter-${c.number}.xhtml"/></navPoint>';
  }).join();
  add(
    'OEBPS/toc.ncx',
    '<?xml version="1.0" encoding="utf-8"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head><meta name="dtb:uid" content="$id"/></head><docTitle><text>$title</text></docTitle><navMap>$nav</navMap></ncx>',
  );
  for (final chapter in sorted) {
    final body = contents[chapter.number]!
        .map((p) => '<p>${safeChapterHtml(p)}</p>')
        .join();
    add(
      'OEBPS/chapter-${chapter.number}.xhtml',
      '<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>${clean(chapter.title)}</title></head><body><h1>${clean(chapter.title)}</h1>$body</body></html>',
    );
  }
  final encoded = ZipEncoder().encode(archive);
  if (encoded == null ||
      encoded.length > 50 * 1024 * 1024 ||
      archive.files.fold<int>(0, (a, f) => a + f.size) > 80 * 1024 * 1024)
    throw const FormatException('Livre trop volumineux.');
  return Uint8List.fromList(encoded);
}

/// Per-book temporary download, never in the EPUB library. Explicitly cleaned
/// after a complete operation. Existing verified chapters survive interruption.
class OnlineDownloadCache {
  OnlineDownloadCache(this.root);
  final Directory root;
  Directory _dir(String slug) =>
      Directory('${root.path}/${NovelApi.validSlug(slug)}');
  String _manifest(List<OnlineChapter> chapters) => sha256
      .convert(
        utf8.encode(
          jsonEncode(chapters.map((c) => [c.number, c.title]).toList()),
        ),
      )
      .toString();
  Future<void> prepare(
    String slug,
    List<OnlineChapter> chapters, {
    required bool refresh,
  }) async {
    final dir = _dir(slug);
    await dir.create(recursive: true);
    final meta = File('${dir.path}/manifest.json');
    final manifest = _manifest(chapters);
    if (await meta.exists()) {
      try {
        final v = jsonDecode(await meta.readAsString());
        if (v is Map && v['hash'] == manifest && v['refresh'] == refresh)
          return;
      } catch (_) {}
      await dir.delete(recursive: true);
      await dir.create(recursive: true);
    }
    await meta.writeAsString(
      jsonEncode({'hash': manifest, 'refresh': refresh}),
      flush: true,
    );
  }

  Future<List<String>?> read(String slug, num number) async {
    final file = File('${_dir(slug).path}/$number.json');
    if (!await file.exists()) return null;
    try {
      final data = jsonDecode(await file.readAsString());
      if (data is List && data.every((e) => e is String))
        return data.cast<String>();
    } catch (_) {}
    return null;
  }

  Future<void> save(String slug, num number, List<String> paragraphs) async {
    final file = File('${_dir(slug).path}/$number.json');
    final stage = File('${file.path}.tmp');
    try {
      await stage.writeAsString(jsonEncode(paragraphs), flush: true);
      await stage.rename(file.path);
    } finally {
      if (await stage.exists()) await stage.delete();
    }
  }

  Future<int> pendingCount(String slug) async {
    final dir = _dir(slug);
    if (!await dir.exists()) return 0;
    var count = 0;
    await for (final item in dir.list(followLinks: false)) {
      final name = item.uri.pathSegments.where((s) => s.isNotEmpty).last;
      if (item is File && RegExp(r'^\d+(?:\.\d+)?\.json$').hasMatch(name))
        count++;
    }
    return count;
  }

  Future<void> clear(String slug) async {
    final dir = _dir(slug);
    if (await dir.exists()) await dir.delete(recursive: true);
  }
}

/// Collects a complete, consistent chapter list without modifying the library.
/// The staging cache permits a stopped pass to resume for the exact same list.
class OnlineNovelDownloader {
  OnlineNovelDownloader(
    this.api,
    this.cache, {
    this.pause = Duration.zero,
    this.maxParallel = 1,
    this.maxRetries = 8,
    this.retryBase = const Duration(seconds: 2),
    this.retryMax = const Duration(minutes: 1),
  }) : assert(maxParallel >= 1 && maxParallel <= 16),
       assert(maxRetries >= 0);
  final NovelApi api;
  final OnlineDownloadCache cache;
  final Duration pause;
  final int maxParallel, maxRetries;
  final Duration retryBase, retryMax;

  Future<(List<OnlineChapter>, Map<num, List<String>>)> collect(
    String slug, {
    required bool refresh,
    required bool Function() cancelled,
    void Function(int done, int total)? onProgress,
    void Function(String message)? onWaiting,
    void Function()? onResumed,
  }) async {
    // Shared cooldown prevents the parallel workers retrying in a burst.
    final clock = Stopwatch()..start();
    var blockUntil = 0, nextAllowed = 0, initialSlots = maxParallel;
    bool waiting = false;
    Object? failure;
    StackTrace? failureTrace;
    Future<void> waitUntil(int target) async {
      while (!cancelled() &&
          failure == null &&
          clock.elapsedMilliseconds < target) {
        final remaining = target - clock.elapsedMilliseconds;
        await Future<void>.delayed(
          Duration(milliseconds: remaining < 200 ? remaining : 200),
        );
      }
      if (cancelled() || failure != null)
        throw const FormatException(
          'Téléchargement interrompu ; la reprise reste disponible.',
        );
    }

    Future<void> takeSlot() async {
      while (true) {
        if (cancelled() || failure != null)
          throw const FormatException(
            'Téléchargement interrompu ; la reprise reste disponible.',
          );
        final now = clock.elapsedMilliseconds;
        if (now < blockUntil) {
          await waitUntil(blockUntil);
          continue;
        }
        if (initialSlots > 0) {
          initialSlots--;
          if (initialSlots == 0) nextAllowed = now + pause.inMilliseconds;
          return;
        }
        if (now < nextAllowed) {
          await waitUntil(nextAllowed);
          continue;
        }
        nextAllowed = now + pause.inMilliseconds;
        return;
      }
    }

    Future<T> retry<T>(Future<T> Function() request) async {
      var attempts = 0;
      while (true) {
        await takeSlot();
        try {
          final result = await request();
          if (waiting && clock.elapsedMilliseconds >= blockUntil) {
            waiting = false;
            onResumed?.call();
          }
          return result;
        } on NovelTemporaryException catch (e) {
          if (attempts++ >= maxRetries) rethrow;
          final exponent = (attempts - 1).clamp(0, 16);
          final backoff = (retryBase.inMilliseconds * (1 << exponent)).clamp(
            0,
            retryMax.inMilliseconds,
          );
          final retryAfter = e.retryAfter.inMilliseconds;
          final delay = backoff > retryAfter ? backoff : retryAfter;
          final until = clock.elapsedMilliseconds + delay;
          final notify = !waiting || until > blockUntil + 1000;
          if (until > blockUntil) blockUntil = until;
          // After any interruption, pace all retries instead of opening another burst.
          initialSlots = 0;
          if (blockUntil > nextAllowed) nextAllowed = blockUntil;
          waiting = true;
          if (notify)
            onWaiting?.call('${e.message} Nouvelle tentative automatique…');
        }
      }
    }

    final (items, _) = await retry(
      () => api.chapters(slug, requireFresh: true),
    );
    if (items.isEmpty)
      throw const FormatException('Aucun chapitre disponible.');
    // The initial chapter-list request is not part of the chapter worker pool.
    if (blockUntil == 0) {
      initialSlots = maxParallel;
      nextAllowed = 0;
    }
    onProgress?.call(0, items.length);
    await cache.prepare(slug, items, refresh: refresh);
    final content = <num, List<String>>{};
    var bytes = 0;
    var next = 0;
    Future<void> worker() async {
      while (next < items.length && !cancelled() && failure == null) {
        final chapter = items[next++];
        try {
          var paragraphs = await cache.read(slug, chapter.number);
          if (paragraphs == null) {
            if (cancelled() || failure != null) return;
            (paragraphs, _) = await retry(
              () => api.content(slug, chapter.number, requireFresh: true),
            );
            // Keep valid in-flight responses even if another worker failed.
            await cache.save(slug, chapter.number, paragraphs);
          }
          bytes += paragraphs.fold<int>(0, (n, p) => n + utf8.encode(p).length);
          if (bytes > 60 * 1024 * 1024) {
            throw const FormatException(
              'Roman trop volumineux pour la création EPUB.',
            );
          }
          content[chapter.number] = paragraphs;
          onProgress?.call(content.length, items.length);
        } catch (e, trace) {
          failure ??= e;
          failureTrace ??= trace;
          return;
        }
      }
    }

    await Future.wait(
      List.generate(
        maxParallel < items.length ? maxParallel : items.length,
        (_) => worker(),
      ),
    );
    if (failure != null) Error.throwWithStackTrace(failure!, failureTrace!);
    if (cancelled()) {
      throw const FormatException(
        'Téléchargement interrompu ; la reprise reste disponible.',
      );
    }
    final (latest, _) = await retry(
      () => api.chapters(slug, requireFresh: true),
    );
    if (items.length != latest.length ||
        List.generate(
          items.length,
          (i) =>
              items[i].number == latest[i].number &&
              items[i].title == latest[i].title,
        ).contains(false)) {
      throw const FormatException(
        'La liste des chapitres a changé pendant le téléchargement. Recommencez pour éviter un livre incomplet.',
      );
    }
    return (items, content);
  }
}

/// Cover URLs come from a remote catalogue; never load arbitrary origins.
Uri? validCoverUrl(String value) {
  final uri = Uri.tryParse(value);
  if (uri == null ||
      uri.scheme != 'https' ||
      uri.host != 'novelfrance.fr' ||
      !uri.hasAbsolutePath ||
      !uri.path.startsWith('/uploads/covers/') ||
      !uri.isAbsolute ||
      uri.userInfo.isNotEmpty ||
      uri.hasPort ||
      uri.hasQuery ||
      uri.hasFragment ||
      uri.pathSegments.any((p) => p == '.' || p == '..'))
    return null;
  return uri;
}
