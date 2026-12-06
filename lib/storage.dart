import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:crypto/crypto.dart';
import 'package:epubx/epubx.dart';
import 'package:flutter/services.dart';
import 'package:image/image.dart' as img;
import 'package:path_provider/path_provider.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'book_update.dart';
import 'novel_online.dart';

/// Decode off the UI thread and reject images whose encoded or decoded size
/// would put excessive pressure on a mobile device.
Uint8List prepareCover(Uint8List bytes) {
  if (bytes.isEmpty || bytes.length > 12 * 1024 * 1024) {
    throw const FormatException('L’image doit faire moins de 12 Mo.');
  }
  try {
    final decoder = img.findDecoderForData(bytes);
    final info = decoder?.startDecode(bytes);
    if (info == null ||
        info.width <= 0 ||
        info.height <= 0 ||
        info.width * info.height > 20 * 1000 * 1000 ||
        info.width > 10000 ||
        info.height > 10000) {
      throw const FormatException('Image invalide ou trop grande.');
    }
    final image = decoder!.decodeFrame(0);
    if (image == null) throw const FormatException('Image illisible.');
    final maxSide = image.width > image.height ? image.width : image.height;
    final resized = maxSide <= 1200
        ? img.bakeOrientation(image)
        : image.width >= image.height
        ? img.copyResize(
            image,
            width: 1200,
            interpolation: img.Interpolation.average,
          )
        : img.copyResize(
            image,
            height: 1200,
            interpolation: img.Interpolation.average,
          );
    return Uint8List.fromList(img.encodeJpg(resized, quality: 86));
  } on FormatException {
    rethrow;
  } catch (_) {
    throw const FormatException('Image illisible ou non prise en charge.');
  }
}

class Book {
  final String id;
  final String title;
  final String author;
  bool hasCover;
  String? cfi;
  double progress;
  List<String> categories;
  final String? onlineSlug;
  final String onlineDescription, onlineCoverUrl;
  final int onlineChapterCount;
  bool onlinePending;
  Book({
    required this.id,
    required this.title,
    required this.author,
    this.hasCover = false,
    this.cfi,
    this.progress = 0,
    List<String>? categories,
    this.onlineSlug,
    this.onlineDescription = '',
    this.onlineCoverUrl = '',
    this.onlineChapterCount = 0,
    this.onlinePending = false,
  }) : categories = categories ?? [];
  factory Book.fromJson(Map<String, dynamic> m) => Book(
    id: m['id'] as String,
    title: m['title'] as String,
    author: m['author'] as String? ?? '',
    hasCover: m['cover'] as bool? ?? false,
    cfi: m['cfi'] as String?,
    progress: (m['progress'] as num?)?.toDouble() ?? 0,
    categories: (m['categories'] as List?)?.whereType<String>().toList() ?? [],
    onlineSlug: m['onlineSlug'] as String?,
    onlineDescription: m['onlineDescription'] as String? ?? '',
    onlineCoverUrl: m['onlineCoverUrl'] as String? ?? '',
    onlineChapterCount: (m['onlineChapterCount'] as int?) ?? 0,
    onlinePending: m['onlinePending'] as bool? ?? false,
  );
  Map<String, dynamic> toJson() => {
    'id': id,
    'title': title,
    'author': author,
    'cover': hasCover,
    'cfi': cfi,
    'progress': progress,
    'categories': categories,
    if (onlineSlug != null) 'onlineSlug': onlineSlug,
    if (onlineSlug != null) 'onlineDescription': onlineDescription,
    if (onlineSlug != null) 'onlineCoverUrl': onlineCoverUrl,
    if (onlineSlug != null) 'onlineChapterCount': onlineChapterCount,
    if (onlinePending) 'onlinePending': true,
  };
}

class Library {
  static const native = MethodChannel('com.epinal.reader/native');
  late SharedPreferences prefs;
  late Directory dir;
  List<Book> books = [];
  List<String> categories = [];
  Future<void> init() async {
    prefs = await SharedPreferences.getInstance();
    categories = prefs.getStringList('categories.v1') ?? [];
    final root = await getApplicationDocumentsDirectory();
    dir = Directory('${root.path}/books');
    await dir.create(recursive: true);
    try {
      books = (jsonDecode(prefs.getString('library.v2') ?? '[]') as List)
          .map((v) => Book.fromJson(Map<String, dynamic>.from(v as Map)))
          .toList();
    } catch (_) {
      books = [];
    }
    if (Platform.isAndroid && !(prefs.getBool('legacy.migrated') ?? false)) {
      await migrate();
    }
  }

  /// The online import keeps its stable slug-to-book link in preferences.
  /// Return existing library objects only; stale links never create a book.
  List<Book> get novelReaderBooks {
    final ids = <String>{};
    for (final key in prefs.getKeys().where(
      (k) => k.startsWith('novelreader.book.'),
    )) {
      try {
        final id = prefs.getString(key);
        if (id != null && id.isNotEmpty) ids.add(id);
      } catch (_) {
        /* Ignore unrelated or corrupt preferences. */
      }
    }
    return books
        .where((book) => ids.contains(book.id) || book.onlineSlug != null)
        .toList();
  }

  File file(Book b) => File('${dir.path}/${b.id}.epub');
  File cover(Book b) => File('${dir.path}/${b.id}.jpg');
  Future<void> save() async => prefs.setString(
    'library.v2',
    jsonEncode(books.map((b) => b.toJson()).toList()),
  );

  /// Category names are unique ignoring case and surrounding whitespace.
  String validateCategory(String name, {String? except}) {
    final clean = name.trim().replaceAll(RegExp(r'\s+'), ' ');
    if (clean.isEmpty)
      throw const FormatException('Saisissez un nom de catégorie.');
    if (clean.length > 40)
      throw const FormatException(
        'Le nom doit contenir 40 caractères maximum.',
      );
    if (categories.any(
      (c) => c != except && c.toLowerCase() == clean.toLowerCase(),
    )) {
      throw const FormatException('Cette catégorie existe déjà.');
    }
    return clean;
  }

  Future<void> createCategory(String name) async {
    final clean = validateCategory(name);
    categories.add(clean);
    categories.sort((a, b) => a.toLowerCase().compareTo(b.toLowerCase()));
    await prefs.setStringList('categories.v1', categories);
  }

  Future<void> renameCategory(String oldName, String name) async {
    final clean = validateCategory(name, except: oldName);
    final index = categories.indexOf(oldName);
    if (index == -1) return;
    categories[index] = clean;
    categories.sort((a, b) => a.toLowerCase().compareTo(b.toLowerCase()));
    for (final book in books) {
      book.categories = book.categories
          .map((c) => c == oldName ? clean : c)
          .toList();
    }
    await save();
    await prefs.setStringList('categories.v1', categories);
  }

  Future<void> deleteCategory(String name) async {
    categories.remove(name);
    for (final book in books) {
      book.categories.removeWhere((c) => c == name);
    }
    await save();
    await prefs.setStringList('categories.v1', categories);
  }

  Future<void> classify(Book book, Iterable<String> selected) async {
    final choices = selected.toSet();
    book.categories = categories.where(choices.contains).toList();
    await save();
  }

  Future<void> migrate() async {
    try {
      final data = await native.invokeMapMethod<String, dynamic>('legacyBooks');
      if (data == null) return;
      final old = jsonDecode(data['books'] as String) as List;
      bool complete = true;
      for (final item in old) {
        final id = (item as Map)['id'] as String?;
        if (id == null || !RegExp(r'^[a-f0-9-]+$').hasMatch(id)) {
          complete = false;
          continue;
        }
        final f = File('${data['filesDir']}/$id.epub');
        if (!await f.exists()) {
          complete = false;
          continue;
        }
        try {
          await importFile(f);
        } catch (_) {
          complete = false;
        }
      }
      if (complete) await prefs.setBool('legacy.migrated', true);
    } catch (_) {
      /* Retry migration on the next launch. */
    }
  }

  Book? onlineBook(String slug) {
    final id = prefs.getString('novelreader.book.$slug');
    return books.where((b) => b.id == id || b.onlineSlug == slug).firstOrNull;
  }

  /// Register only metadata: no chapter or placeholder EPUB is created.
  Future<Book> addOnlineNovel(OnlineNovel novel) async {
    NovelApi.validSlug(novel.slug);
    final existing = onlineBook(novel.slug);
    if (existing != null) return existing;
    final id = 'online-${sha256.convert(utf8.encode(novel.slug))}';
    if (books.any((b) => b.id == id)) {
      throw const FormatException('Un livre utilise déjà cet identifiant.');
    }
    final book = Book(
      id: id,
      title: novel.title,
      author: novel.author,
      onlineSlug: novel.slug,
      onlineDescription: novel.description,
      onlineCoverUrl: novel.coverUrl,
      onlineChapterCount: novel.chapterCount,
      onlinePending: true,
    );
    books.insert(0, book);
    try {
      await save();
    } catch (_) {
      books.remove(book);
      rethrow;
    }
    await prefs.setString('novelreader.book.${novel.slug}', id);
    return book;
  }

  /// Materialize a metadata-only entry without overwriting an existing book.
  /// A matching file after a crash is safe to finish registering on retry.
  Future<void> completePendingNovel(Book book, String slug, File source) async {
    if (!books.contains(book) ||
        !book.onlinePending ||
        book.onlineSlug != slug) {
      throw const FormatException(
        'Le roman en attente a changé. Aucun livre modifié.',
      );
    }
    final length = await source.length();
    if (length <= 0 || length > 50 * 1024 * 1024) {
      throw const FormatException('EPUB préparé invalide ou trop volumineux.');
    }
    final bytes = await source.readAsBytes();
    await EpubReader.openBook(bytes);
    final dest = file(book);
    if (await dest.exists()) {
      if (await dest.length() != bytes.length ||
          sha256.convert(await dest.readAsBytes()) != sha256.convert(bytes)) {
        throw const FormatException(
          'Un fichier existe déjà pour ce roman. Aucune modification effectuée.',
        );
      }
    } else {
      final stage = File('${dest.path}.pending-tmp');
      try {
        await stage.writeAsBytes(bytes, flush: true);
        if (!books.contains(book) ||
            !book.onlinePending ||
            book.onlineSlug != slug) {
          throw const FormatException(
            'Le roman en attente a changé. Aucun livre modifié.',
          );
        }
        if (await dest.exists())
          throw const FormatException(
            'Le livre a changé pendant la finalisation.',
          );
        await stage.rename(dest.path);
      } finally {
        if (await stage.exists()) await stage.delete();
      }
    }
    book.onlinePending = false;
    try {
      await save();
    } catch (_) {
      book.onlinePending = true;
      rethrow;
    }
  }

  Future<Book> importFile(File source) async {
    final length = await source.length();
    if (length == 0 || length > 100 * 1024 * 1024)
      throw const FormatException('Le fichier doit faire moins de 100 Mo.');
    final bytes = await source.readAsBytes();
    final id = sha256.convert(bytes).toString();
    for (final b in books) {
      if (b.id == id) return b;
    }
    final epub = await EpubReader.openBook(bytes);
    final title = (epub.Title ?? '').trim();
    final b = Book(
      id: id,
      title: title.isEmpty ? 'Livre sans titre' : title,
      author: (epub.Author ?? '').trim(),
    );
    await file(b).writeAsBytes(bytes, flush: true);
    try {
      final image = await epub.readCover();
      if (image != null) {
        await cover(b).writeAsBytes(img.encodeJpg(image, quality: 80));
        b.hasCover = true;
      }
    } catch (_) {
      /* A missing cover does not prevent reading. */
    }
    books.insert(0, b);
    await save();
    return b;
  }

  File previousEdition(Book book) =>
      File('${dir.path}/${book.id}.previous.epub');

  Future<Uint8List> _readEpubForUpdate(File source) async {
    final length = await source.length();
    if (length <= 0 || length > 50 * 1024 * 1024) {
      throw const FormatException(
        'Le fichier doit faire moins de 50 Mo pour cette comparaison.',
      );
    }
    return source.readAsBytes();
  }

  Future<EditionComparison> compareUpdate(Book book, File source) async {
    final oldBytes = await _readEpubForUpdate(file(book));
    final newBytes = await _readEpubForUpdate(source);
    // Check archive limits before the EPUB parser decompresses its contents.
    final comparison = await compute(compareEditions, [oldBytes, newBytes]);
    await EpubReader.openBook(oldBytes);
    await EpubReader.openBook(newBytes);
    return comparison;
  }

  Future<void> applyUpdate(
    Book book,
    File source,
    EditionComparison comparison,
    Map<String, bool> decisions,
  ) async {
    final oldBytes = await _readEpubForUpdate(file(book));
    final newBytes = await _readEpubForUpdate(source);
    final merged = await compute(
      buildUpdatedEdition,
      EditionBuildInput(oldBytes, newBytes, comparison, decisions),
    );
    await EpubReader.openBook(merged);
    final stage = File('${file(book).path}.update-tmp');
    final backupStage = File('${previousEdition(book).path}.tmp');
    try {
      await stage.writeAsBytes(merged, flush: true);
      await backupStage.writeAsBytes(oldBytes, flush: true);
      // Cache must be regenerated for the expanded book; keep IDs and notes.
      await prefs.remove('locations.${book.id}');
      await prefs.setString(
        'edition.backup.${book.id}',
        jsonEncode({
          'cfi': book.cfi,
          'progress': book.progress,
          'sha256': sha256.convert(oldBytes).toString(),
        }),
      );
      await backupStage.rename(previousEdition(book).path);
      // Same-directory rename replaces the live file atomically on Android.
      await stage.rename(file(book).path);
    } finally {
      if (await stage.exists()) await stage.delete();
      if (await backupStage.exists()) await backupStage.delete();
    }
  }

  Future<void> restorePreviousEdition(Book book) async {
    final backup = previousEdition(book);
    if (!await backup.exists())
      throw const FormatException('Aucune version précédente disponible.');
    final bytes = await _readEpubForUpdate(backup);
    await EpubReader.openBook(bytes);
    final stage = File('${file(book).path}.restore-tmp');
    try {
      await stage.writeAsBytes(bytes, flush: true);
      await prefs.remove('locations.${book.id}');
      await stage.rename(file(book).path);
      final saved = prefs.getString('edition.backup.${book.id}');
      // A crash between backup replacement and preference update must never
      // restore a CFI from a different edition.
      Map<String, dynamic>? state;
      try {
        if (saved != null) state = jsonDecode(saved) as Map<String, dynamic>;
      } catch (_) {
        /* use safe reset below */
      }
      if (state?['sha256'] == sha256.convert(bytes).toString()) {
        book.cfi = state?['cfi'] as String?;
        book.progress = (state?['progress'] as num?)?.toDouble() ?? 0;
      } else {
        book.cfi = null;
        book.progress = 0;
      }
      await save();
      await backup.delete();
      await prefs.remove('edition.backup.${book.id}');
    } finally {
      if (await stage.exists()) await stage.delete();
    }
  }

  /// Replaces only the private thumbnail, never the original EPUB or image.
  Future<void> setCustomCover(Book book, File source) async {
    final size = await source.length();
    if (size == 0 || size > 12 * 1024 * 1024) {
      throw const FormatException('L’image doit faire moins de 12 Mo.');
    }
    final result = await compute(prepareCover, await source.readAsBytes());
    final temp = File('${cover(book).path}.tmp');
    try {
      await temp.writeAsBytes(result, flush: true);
      await temp.rename(cover(book).path);
      book.hasCover = true;
      await save();
    } finally {
      if (await temp.exists()) await temp.delete();
    }
  }

  /// Restore the embedded cover if present; otherwise use the placeholder.
  Future<void> restoreOriginalCover(Book book) async {
    final epub = await EpubReader.openBook(await file(book).readAsBytes());
    final image = await epub.readCover();
    if (image == null) {
      if (await cover(book).exists()) await cover(book).delete();
      book.hasCover = false;
    } else {
      final temp = File('${cover(book).path}.tmp');
      try {
        await temp.writeAsBytes(img.encodeJpg(image, quality: 80), flush: true);
        await temp.rename(cover(book).path);
        book.hasCover = true;
      } finally {
        if (await temp.exists()) await temp.delete();
      }
    }
    await save();
  }

  Future<void> remove(Book b) async {
    books.removeWhere((v) => v.id == b.id);
    await save();
    await prefs.remove('marks.${b.id}');
    await prefs.remove('highlights.${b.id}');
    await prefs.remove('locations.${b.id}');
    await prefs.remove('edition.backup.${b.id}');
    if (await previousEdition(b).exists()) await previousEdition(b).delete();
    if (await file(b).exists()) await file(b).delete();
    if (await cover(b).exists()) await cover(b).delete();
  }

  List<Map<String, dynamic>> entries(String kind, Book b) {
    try {
      return (jsonDecode(prefs.getString('$kind.${b.id}') ?? '[]') as List)
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
    } catch (_) {
      return [];
    }
  }

  Future<void> putEntries(
    String kind,
    Book b,
    List<Map<String, dynamic>> entries,
  ) async => prefs.setString('$kind.${b.id}', jsonEncode(entries));
}
