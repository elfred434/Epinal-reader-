import 'dart:io';
import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:html/parser.dart' as html;
import 'package:path_provider/path_provider.dart';

import 'book_update_review.dart';
import 'book_export.dart';
import 'novel_text_export.dart';
import 'novel_online.dart';
import 'operation_page.dart';
import 'novel_progress.dart';
import 'storage.dart';

class NovelOnlinePage extends StatefulWidget {
  const NovelOnlinePage({super.key, required this.library, this.api});
  final Library library;
  final NovelApi? api;
  @override
  State<NovelOnlinePage> createState() => _NovelOnlinePageState();
}

class _NovelOnlinePageState extends State<NovelOnlinePage> {
  late final NovelApi api;
  final search = TextEditingController();
  List<OnlineNovel> novels = [];
  int page = 1;
  String genre = '', status = '', sort = '';
  bool loading = false, more = false, stale = false;
  String? error;
  int generation = 0;
  @override
  void initState() {
    super.initState();
    api = widget.api ?? NovelApi();
    load();
  }

  @override
  void dispose() {
    if (widget.api == null) api.close();
    search.dispose();
    super.dispose();
  }

  Future<void> load({int? nextPage}) async {
    final run = ++generation;
    final target = nextPage ?? 1;
    setState(() {
      loading = true;
      error = null;
    });
    try {
      final (items, hasMore, isStale) = await api.browse(
        page: target,
        search: search.text.trim(),
        genre: genre,
        status: status,
        sort: sort,
      );
      if (!mounted || run != generation) return;
      setState(() {
        novels = items;
        page = target;
        more = hasMore;
        stale = isStale;
      });
    } catch (e) {
      if (mounted && run == generation) setState(() => error = _error(e));
    } finally {
      if (mounted && run == generation) setState(() => loading = false);
    }
  }

  Future<void> open(OnlineNovel novel) async {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) =>
            NovelDetailPage(library: widget.library, novel: novel, api: api),
      ),
    );
    if (mounted) setState(() {});
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      title: const Text('Romans en ligne'),
      actions: [
        IconButton(
          tooltip: 'Ma liste',
          onPressed: () => Navigator.push(
            context,
            MaterialPageRoute<void>(
              builder: (_) => NovelSavedPage(library: widget.library, api: api),
            ),
          ),
          icon: const Icon(Icons.bookmarks_outlined),
        ),
        IconButton(
          tooltip: 'Sauvegarde',
          onPressed: () => Navigator.push(
            context,
            MaterialPageRoute<void>(
              builder: (_) => NovelBackupPage(library: widget.library),
            ),
          ),
          icon: const Icon(Icons.backup_outlined),
        ),
        IconButton(
          tooltip: 'Historique',
          onPressed: () => Navigator.push(
            context,
            MaterialPageRoute<void>(
              builder: (_) =>
                  NovelHistoryPage(library: widget.library, api: api),
            ),
          ),
          icon: const Icon(Icons.history),
        ),
      ],
    ),
    body: Column(
      children: [
        Padding(
          padding: const EdgeInsets.all(16),
          child: Row(
            children: [
              Expanded(
                child: TextField(
                  controller: search,
                  maxLength: 80,
                  textInputAction: TextInputAction.search,
                  onSubmitted: (_) => load(),
                  decoration: const InputDecoration(
                    labelText: 'Titre ou auteur',
                    counterText: '',
                    prefixIcon: Icon(Icons.search),
                  ),
                ),
              ),
              IconButton(
                tooltip: 'Rechercher',
                onPressed: loading ? null : () => load(),
                icon: const Icon(Icons.arrow_forward),
              ),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 16),
          child: Wrap(
            spacing: 8,
            runSpacing: 4,
            children: [
              DropdownButton<String>(
                value: genre,
                hint: const Text('Genre'),
                items: const [
                  DropdownMenuItem(value: '', child: Text('Tous les genres')),
                  DropdownMenuItem(value: 'action', child: Text('Action')),
                  DropdownMenuItem(value: 'adult', child: Text('ADULT')),
                  DropdownMenuItem(value: 'adulte', child: Text('Adulte')),
                  DropdownMenuItem(
                    value: 'adventure',
                    child: Text('ADVENTURE'),
                  ),
                  DropdownMenuItem(
                    value: 'anti-h-ros',
                    child: Text('Anti-Héros'),
                  ),
                  DropdownMenuItem(
                    value: 'arts-martiaux',
                    child: Text('Arts Martiaux'),
                  ),
                  DropdownMenuItem(value: 'aventure', child: Text('Aventure')),
                  DropdownMenuItem(value: 'com-die', child: Text('Comédie')),
                  DropdownMenuItem(value: 'comedy', child: Text('COMEDY')),
                  DropdownMenuItem(value: 'culture', child: Text('CULTURE')),
                  DropdownMenuItem(
                    value: 'dark-fantasy',
                    child: Text('Dark-Fantasy'),
                  ),
                  DropdownMenuItem(value: 'drama', child: Text('Drama')),
                  DropdownMenuItem(value: 'eastern', child: Text('EASTERN')),
                  DropdownMenuItem(value: 'ecchi', child: Text('Ecchi')),
                  DropdownMenuItem(value: 'enqu-te', child: Text('Enquête')),
                  DropdownMenuItem(
                    value: 'fan-fiction',
                    child: Text('Fan-fiction'),
                  ),
                  DropdownMenuItem(
                    value: 'fantaisie',
                    child: Text('Fantaisie'),
                  ),
                  DropdownMenuItem(
                    value: 'fantastique',
                    child: Text('Fantastique'),
                  ),
                  DropdownMenuItem(value: 'fantasy', child: Text('FANTASY')),
                  DropdownMenuItem(value: 'game', child: Text('Game')),
                ],
                onChanged: loading
                    ? null
                    : (v) {
                        setState(() => genre = v ?? '');
                        load();
                      },
              ),
              DropdownButton<String>(
                value: status,
                items: const [
                  DropdownMenuItem(value: '', child: Text('Tous les statuts')),
                  DropdownMenuItem(value: 'ONGOING', child: Text('En cours')),
                  DropdownMenuItem(value: 'COMPLETED', child: Text('Terminé')),
                ],
                onChanged: loading
                    ? null
                    : (v) {
                        setState(() => status = v ?? '');
                        load();
                      },
              ),
              DropdownButton<String>(
                value: sort,
                items: const [
                  DropdownMenuItem(value: '', child: Text('Tri par défaut')),
                  DropdownMenuItem(value: 'popular', child: Text('Popularité')),
                  DropdownMenuItem(value: 'rating', child: Text('Note')),
                ],
                onChanged: loading
                    ? null
                    : (v) {
                        setState(() => sort = v ?? '');
                        load();
                      },
              ),
            ],
          ),
        ),
        if (loading) const LinearProgressIndicator(),
        if (stale)
          const Padding(
            padding: EdgeInsets.all(8),
            child: Text('Catalogue issu du cache : il peut être périmé.'),
          ),
        if (error != null)
          Padding(
            padding: const EdgeInsets.all(12),
            child: Row(
              children: [
                Expanded(child: Text(error!)),
                TextButton(
                  onPressed: () => load(nextPage: page),
                  child: const Text('Réessayer'),
                ),
              ],
            ),
          ),
        Expanded(
          child: novels.isEmpty
              ? const Center(child: Text('Aucun roman à afficher.'))
              : ListView.builder(
                  itemCount: novels.length,
                  itemBuilder: (context, index) {
                    final novel = novels[index];
                    return ListTile(
                      leading: NovelCover(novel: novel, width: 48, height: 68),
                      isThreeLine: true,
                      title: Text(novel.title),
                      subtitle: Text(
                        '${novel.author} · ${novel.chapterCount} chapitre(s)',
                      ),
                      trailing: const Icon(Icons.chevron_right),
                      onTap: () => open(novel),
                    );
                  },
                ),
        ),
        SafeArea(
          top: false,
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              TextButton(
                onPressed: loading || page <= 1
                    ? null
                    : () => load(nextPage: page - 1),
                child: const Text('Précédent'),
              ),
              Text('Page $page'),
              TextButton(
                onPressed: loading || !more
                    ? null
                    : () => load(nextPage: page + 1),
                child: const Text('Suivant'),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}

class NovelCover extends StatelessWidget {
  const NovelCover({
    super.key,
    required this.novel,
    this.width = 100,
    this.height = 145,
  });
  final OnlineNovel novel;
  final double width, height;
  @override
  Widget build(BuildContext context) {
    Widget placeholder() => Container(
      width: width,
      height: height,
      color: Theme.of(context).colorScheme.surfaceContainerHighest,
      child: const Icon(Icons.menu_book_outlined),
    );
    final url = validCoverUrl(novel.coverUrl);
    return ClipRRect(
      borderRadius: BorderRadius.circular(5),
      child: url == null
          ? placeholder()
          : Image.network(
              url.toString(),
              width: width,
              height: height,
              fit: BoxFit.cover,
              cacheWidth: 300,
              errorBuilder: (_, _, _) => placeholder(),
            ),
    );
  }
}

String _error(Object e) => e is FormatException
    ? e.message
    : 'Connexion impossible. Vérifiez votre réseau et réessayez.';

class NovelSavedPage extends StatefulWidget {
  const NovelSavedPage({super.key, required this.library, required this.api});
  final Library library;
  final NovelApi api;
  @override
  State<NovelSavedPage> createState() => _NovelSavedPageState();
}

class _NovelSavedPageState extends State<NovelSavedPage> {
  String filter = '';
  @override
  Widget build(BuildContext context) {
    final progress = NovelProgress(widget.library.prefs);
    final novels = progress.saved
        .where((n) => filter.isEmpty || progress.category(n.slug) == filter)
        .toList();
    return Scaffold(
      appBar: AppBar(title: const Text('Ma liste de romans')),
      body: Column(
        children: [
          DropdownButton<String>(
            value: filter,
            items: const [
              DropdownMenuItem(value: '', child: Text('Toutes les catégories')),
              DropdownMenuItem(value: 'favorite', child: Text('Favori')),
              DropdownMenuItem(value: 'reading', child: Text('En cours')),
              DropdownMenuItem(value: 'plan', child: Text('À lire')),
              DropdownMenuItem(value: 'finished', child: Text('Terminé')),
            ],
            onChanged: (v) => setState(() => filter = v ?? ''),
          ),
          Expanded(
            child: novels.isEmpty
                ? const Center(child: Text('Aucun roman dans cette liste.'))
                : ListView.builder(
                    itemCount: novels.length,
                    itemBuilder: (context, i) {
                      final n = novels[i];
                      return ListTile(
                        leading: NovelCover(novel: n, width: 42, height: 58),
                        title: Text(n.title),
                        subtitle: Text(n.author),
                        onTap: () async {
                          await Navigator.push(
                            context,
                            MaterialPageRoute<void>(
                              builder: (_) => NovelDetailPage(
                                library: widget.library,
                                novel: n,
                                api: widget.api,
                              ),
                            ),
                          );
                          if (mounted) setState(() {});
                        },
                      );
                    },
                  ),
          ),
        ],
      ),
    );
  }
}

class NovelBackupPage extends StatefulWidget {
  const NovelBackupPage({super.key, required this.library});
  final Library library;
  @override
  State<NovelBackupPage> createState() => _NovelBackupPageState();
}

class _NovelBackupPageState extends State<NovelBackupPage> {
  bool busy = false;
  String? message;
  Future<void> backup() async {
    setState(() {
      busy = true;
      message = null;
    });
    try {
      final bytes = Uint8List.fromList(
        utf8.encode(NovelBackup.encode(widget.library.prefs)),
      );
      final path = await FilePicker.platform.saveFile(
        dialogTitle: 'Sauvegarder la progression',
        fileName: 'epinal-romans-sauvegarde.json',
        type: FileType.custom,
        allowedExtensions: ['json'],
        bytes: bytes,
      );
      if (mounted && path != null)
        setState(() => message = 'Sauvegarde enregistrée.');
    } catch (_) {
      if (mounted)
        setState(() => message = 'Impossible d’enregistrer la sauvegarde.');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> restore() async {
    setState(() {
      busy = true;
      message = null;
    });
    try {
      final picked = await FilePicker.platform.pickFiles(
        type: FileType.custom,
        allowedExtensions: ['json'],
      );
      if (picked == null) return;
      final f = picked.files.single;
      if (f.size > 2 * 1024 * 1024 || f.path == null)
        throw const FormatException('Fichier invalide ou trop volumineux.');
      final file = File(f.path!);
      if (await file.length() > 2 * 1024 * 1024)
        throw const FormatException('Sauvegarde trop volumineuse.');
      await NovelBackup.restore(
        widget.library.prefs,
        await file.readAsString(),
      );
      if (mounted)
        setState(() => message = 'Progression et catégories fusionnées.');
    } catch (e) {
      if (mounted)
        setState(
          () => message = e is FormatException
              ? e.message
              : 'Impossible de lire la sauvegarde.',
        );
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Sauvegarde des romans')),
    body: ListView(
      padding: const EdgeInsets.all(20),
      children: [
        const Text(
          'Sauvegardez ou restaurez les marques de lecture, l’historique et les catégories. La restauration fusionne les données sans supprimer les livres.',
        ),
        const SizedBox(height: 12),
        const Text(
          'Les EPUB et chapitres téléchargés ne sont pas inclus. Exportez séparément chaque livre depuis la bibliothèque.',
        ),
        const SizedBox(height: 16),
        FilledButton.icon(
          onPressed: busy ? null : backup,
          icon: const Icon(Icons.upload_file),
          label: const Text('Exporter la sauvegarde'),
        ),
        OutlinedButton.icon(
          onPressed: busy ? null : restore,
          icon: const Icon(Icons.download),
          label: const Text('Importer une sauvegarde'),
        ),
        if (message != null)
          Padding(padding: const EdgeInsets.all(12), child: Text(message!)),
      ],
    ),
  );
}

class NovelHistoryPage extends StatelessWidget {
  const NovelHistoryPage({super.key, required this.library, required this.api});
  final Library library;
  final NovelApi api;
  @override
  Widget build(BuildContext context) {
    final history = NovelProgress(library.prefs).history;
    return Scaffold(
      appBar: AppBar(title: const Text('Historique des romans')),
      body: history.isEmpty
          ? const Center(child: Text('Aucun chapitre lu.'))
          : ListView.builder(
              itemCount: history.length,
              itemBuilder: (context, i) {
                final item = history[i];
                final slug = item['slug'] as String;
                final novel = OnlineNovel(
                  slug: slug,
                  title: item['title'] as String,
                  author: item['author'] as String? ?? '',
                  description: '',
                  chapterCount: 0,
                  coverUrl: item['cover'] as String? ?? '',
                );
                return ListTile(
                  leading: NovelCover(novel: novel, width: 42, height: 58),
                  title: Text(item['title'] as String),
                  subtitle: Text(
                    '${item['chapter']} · Chapitre ${item['number']}',
                  ),
                  onTap: () => Navigator.push(
                    context,
                    MaterialPageRoute<void>(
                      builder: (_) => NovelDetailPage(
                        library: library,
                        novel: novel,
                        api: api,
                      ),
                    ),
                  ),
                );
              },
            ),
    );
  }
}

/// Owns its API when opening a metadata-only book from the shelf.
class PendingNovelPage extends StatefulWidget {
  const PendingNovelPage({
    super.key,
    required this.library,
    required this.book,
  });
  final Library library;
  final Book book;
  @override
  State<PendingNovelPage> createState() => _PendingNovelPageState();
}

class _PendingNovelPageState extends State<PendingNovelPage> {
  final api = NovelApi();
  @override
  void dispose() {
    api.close();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => NovelDetailPage(
    library: widget.library,
    api: api,
    novel: OnlineNovel(
      slug: widget.book.onlineSlug!,
      title: widget.book.title,
      author: widget.book.author,
      description: widget.book.onlineDescription,
      coverUrl: widget.book.onlineCoverUrl,
      chapterCount: widget.book.onlineChapterCount,
    ),
  );
}

class NovelDetailPage extends StatefulWidget {
  const NovelDetailPage({
    super.key,
    required this.library,
    required this.novel,
    required this.api,
  });
  final Library library;
  final OnlineNovel novel;
  final NovelApi api;
  @override
  State<NovelDetailPage> createState() => _NovelDetailPageState();
}

class _NovelDetailPageState extends State<NovelDetailPage> {
  List<OnlineChapter> chapters = [];
  bool loading = false, stale = false, downloading = false, cancel = false;
  String? error;
  int done = 0, total = 0, chapterPage = 0;
  NovelProgress get progress => NovelProgress(widget.library.prefs);
  String get key => 'novelreader.book.${widget.novel.slug}';
  Book? get linked => widget.library.onlineBook(widget.novel.slug);

  Future<void> addToLibrary() async {
    if (downloading || linked != null) return;
    setState(() {
      downloading = true;
      error = null;
    });
    try {
      await widget.library.addOnlineNovel(widget.novel);
      if (mounted)
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'Roman ajouté. Ses chapitres ne sont pas encore téléchargés.',
            ),
          ),
        );
    } catch (e) {
      if (mounted) setState(() => error = _error(e));
    } finally {
      if (mounted) setState(() => downloading = false);
    }
  }

  @override
  void initState() {
    super.initState();
    load();
  }

  @override
  void dispose() {
    cancel = true;
    super.dispose();
  }

  Future<void> load() async {
    setState(() {
      loading = true;
      error = null;
    });
    final file = File(
      '${widget.library.dir.parent.path}/novel-chapter-lists/${NovelApi.validSlug(widget.novel.slug)}.json',
    );
    try {
      final (items, isStale) = await widget.api.chapters(widget.novel.slug);
      if (!isStale && items.isNotEmpty) {
        unawaited(() async {
          try {
            await file.parent.create(recursive: true);
            final temp = File('${file.path}.tmp');
            await temp.writeAsString(
              jsonEncode(
                items
                    .map((c) => {'chapterNumber': c.number, 'title': c.title})
                    .toList(),
              ),
              flush: true,
            );
            await temp.rename(file.path);
          } catch (_) {}
        }());
      }
      if (mounted)
        setState(() {
          chapters = items;
          chapterPage = 0;
          stale = isStale;
        });
    } catch (e) {
      try {
        if (!await file.exists() || await file.length() > 4 * 1024 * 1024)
          throw e;
        final raw = jsonDecode(await file.readAsString());
        if (raw is! List || raw.length > 4900) throw e;
        final items = raw.map(OnlineChapter.fromJson).toList()
          ..sort((a, b) => a.number.compareTo(b.number));
        if (items.isEmpty) throw e;
        if (mounted)
          setState(() {
            chapters = items;
            chapterPage = 0;
            stale = true;
          });
      } catch (_) {
        if (mounted) setState(() => error = _error(e));
      }
    } finally {
      if (mounted) setState(() => loading = false);
    }
  }

  Future<void> openChapter(int index) async {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => OnlineChapterPage(
          api: widget.api,
          novel: widget.novel,
          chapters: chapters,
          index: index,
          library: widget.library,
        ),
      ),
    );
    if (mounted) setState(() {});
  }

  Future<void> exportText() async {
    final book = linked;
    if (book == null || downloading) return;
    setState(() {
      downloading = true;
      error = null;
      done = 0;
      total = 0;
    });
    try {
      final file = widget.library.file(book);
      if (await file.length() > 50 * 1024 * 1024)
        throw const FormatException('Livre trop volumineux.');
      final text = await compute(novelEpubToText, await file.readAsBytes());
      final name = exportFileName(
        book.title,
      ).replaceFirst(RegExp(r'\.epub$', caseSensitive: false), '.txt');
      final result = await FilePicker.platform.saveFile(
        dialogTitle: 'Exporter le texte',
        fileName: name,
        type: FileType.custom,
        allowedExtensions: ['txt'],
        bytes: text,
      );
      if (mounted && result != null)
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(const SnackBar(content: Text('Texte exporté.')));
    } catch (e) {
      if (mounted) setState(() => error = _error(e));
    } finally {
      if (mounted) setState(() => downloading = false);
    }
  }

  Future<void> download() async {
    if (downloading) return;
    final book = linked;
    final cache = OnlineDownloadCache(
      Directory('${widget.library.dir.parent.path}/novel-downloads'),
    );
    var pending = 0;
    try {
      pending = await cache.pendingCount(widget.novel.slug);
    } catch (_) {}
    if (!mounted) return;
    final choice = await showDialog<String>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(
          book == null || book.onlinePending
              ? 'Télécharger les chapitres'
              : 'Vérifier la suite',
        ),
        content: Text(
          pending > 0
              ? '$pending chapitre(s) déjà téléchargé(s). Vous pouvez reprendre ou tout retélécharger. Le livre actuel ne sera pas modifié sans confirmation.'
              : book == null || book.onlinePending
              ? 'Télécharger les chapitres disponibles pour créer une copie EPUB dans Épinal ? La connexion Internet et l’espace de stockage seront utilisés.'
              : 'Télécharger les chapitres pour rechercher les ajouts et corrections ? Votre livre actuel restera intact jusqu’à votre confirmation.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(c),
            child: const Text('Annuler'),
          ),
          if (pending > 0)
            TextButton(
              onPressed: () => Navigator.pop(c, 'restart'),
              child: const Text('Tout recommencer'),
            ),
          FilledButton(
            onPressed: () => Navigator.pop(c, 'resume'),
            child: Text(pending > 0 ? 'Reprendre' : 'Continuer'),
          ),
        ],
      ),
    );
    if (choice == null || !mounted) return;
    if (Platform.isAndroid) {
      setState(() {
        downloading = true;
        error = null;
      });
      try {
        await startNovelBackground(
          widget.library,
          widget.novel,
          restart: choice == 'restart',
          existing: book,
        );
        if (!mounted) return;
        await Navigator.push(
          context,
          MaterialPageRoute<void>(
            builder: (_) => OperationsPage(library: widget.library),
          ),
        );
      } catch (e) {
        if (mounted) setState(() => error = _error(e));
      } finally {
        if (mounted) setState(() => downloading = false);
      }
      return;
    }
    setState(() {
      downloading = true;
      cancel = false;
      done = 0;
      total = 0;
      error = null;
    });
    File? temp;
    try {
      if (choice == 'restart') await cache.clear(widget.novel.slug);
      final downloader = OnlineNovelDownloader(
        widget.api,
        cache,
        pause: const Duration(milliseconds: 750),
        maxParallel: 12,
      );
      final (items, content) = await downloader.collect(
        widget.novel.slug,
        refresh: book != null && !book.onlinePending,
        cancelled: () => cancel || !mounted,
        onWaiting: (message) {
          if (mounted) setState(() => error = message);
        },
        onResumed: () {
          if (mounted) setState(() => error = null);
        },
        onProgress: (doneNow, totalNow) {
          if (mounted)
            setState(() {
              done = doneNow;
              total = totalNow;
            });
        },
      );
      final bytes = await compute(_build, (widget.novel, items, content));
      if (!mounted || cancel)
        throw const FormatException(
          'Téléchargement interrompu ; la reprise reste disponible.',
        );
      final directory = await getTemporaryDirectory();
      temp = File(
        '${directory.path}/epinal-novel-${DateTime.now().microsecondsSinceEpoch}.epub',
      );
      await temp.writeAsBytes(bytes, flush: true);
      if (book == null) {
        final created = await widget.library.importFile(temp);
        await widget.library.prefs.setString(key, created.id);
        // A cover failure must never discard a successfully imported book or
        // overwrite a user's previously customized cover.
        if (!created.hasCover && widget.novel.coverUrl.isNotEmpty) {
          File? coverFile;
          try {
            final bytes = await widget.api.cover(widget.novel.coverUrl);
            if (bytes != null) {
              coverFile = File('${temp.path}.cover');
              await coverFile.writeAsBytes(bytes, flush: true);
              await widget.library.setCustomCover(created, coverFile);
            }
          } catch (_) {
            /* Missing or invalid cover: keep the book. */
          } finally {
            if (coverFile != null && await coverFile.exists())
              await coverFile.delete();
          }
        }
        await cache.clear(widget.novel.slug);
        if (mounted)
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(content: Text('Roman ajouté à votre bibliothèque.')),
          );
      } else if (book.onlinePending) {
        await widget.library.completePendingNovel(
          book,
          widget.novel.slug,
          temp,
        );
        await cache.clear(widget.novel.slug);
        if (mounted)
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text('Chapitres ajoutés à votre bibliothèque.'),
            ),
          );
      } else {
        final comparison = await widget.library.compareUpdate(book, temp);
        if (!mounted) return;
        if (comparison.added.isEmpty && comparison.conflicts.isEmpty) {
          await cache.clear(widget.novel.slug);
          if (mounted)
            ScaffoldMessenger.of(context).showSnackBar(
              const SnackBar(content: Text('Aucune nouveauté détectée.')),
            );
          return;
        }
        setState(() => downloading = false);
        final decisions = await Navigator.push<Map<String, bool>>(
          context,
          MaterialPageRoute(
            builder: (_) =>
                BookUpdateReview(bookTitle: book.title, comparison: comparison),
          ),
        );
        if (!mounted || decisions == null) {
          await cache.clear(widget.novel.slug);
          return;
        }
        setState(() => downloading = true);
        await widget.library.applyUpdate(book, temp, comparison, decisions);
        await cache.clear(widget.novel.slug);
        if (mounted)
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text(
                'Suite ajoutée. La version précédente est conservée.',
              ),
            ),
          );
      }
    } catch (e) {
      if (mounted) setState(() => error = _error(e));
    } finally {
      if (temp != null && await temp.exists()) await temp.delete();
      if (mounted) setState(() => downloading = false);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      title: Text(widget.novel.title),
      actions: [
        IconButton(
          tooltip: 'Rafraîchir',
          onPressed: loading || downloading ? null : load,
          icon: const Icon(Icons.refresh),
        ),
      ],
    ),
    body: Column(
      children: [
        if (downloading)
          LinearProgressIndicator(value: total > 0 ? done / total : null),
        if (downloading)
          Padding(
            padding: const EdgeInsets.all(8),
            child: Row(
              children: [
                Expanded(child: Text('Téléchargement : $done/$total')),
                TextButton(
                  onPressed: () => setState(() => cancel = true),
                  child: const Text('Interrompre'),
                ),
              ],
            ),
          ),
        if (error != null)
          Padding(
            padding: const EdgeInsets.all(12),
            child: Text(
              error!,
              style: TextStyle(color: Theme.of(context).colorScheme.error),
            ),
          ),
        if (stale)
          const Padding(
            padding: EdgeInsets.all(8),
            child: Text('Liste issue du cache : elle peut être incomplète.'),
          ),
        Expanded(
          child: CustomScrollView(
            slivers: [
              SliverToBoxAdapter(
                child: Padding(
                  padding: const EdgeInsets.all(16),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Center(
                        child: NovelCover(
                          novel: widget.novel,
                          width: 120,
                          height: 170,
                        ),
                      ),
                      const SizedBox(height: 12),
                      Text(
                        widget.novel.author,
                        style: Theme.of(context).textTheme.titleMedium,
                      ),
                      const SizedBox(height: 8),
                      Text(widget.novel.description),
                      if (widget.novel.genres.isNotEmpty)
                        Text(widget.novel.genres.join(' · ')),
                      if (widget.novel.rating > 0)
                        Text('Note : ${widget.novel.rating}'),
                      const SizedBox(height: 8),
                      Row(
                        children: [
                          const Text('Ma liste : '),
                          DropdownButton<String>(
                            value: progress.category(widget.novel.slug),
                            items: const [
                              DropdownMenuItem(
                                value: '',
                                child: Text('Aucune'),
                              ),
                              DropdownMenuItem(
                                value: 'favorite',
                                child: Text('Favori'),
                              ),
                              DropdownMenuItem(
                                value: 'reading',
                                child: Text('En cours'),
                              ),
                              DropdownMenuItem(
                                value: 'plan',
                                child: Text('À lire'),
                              ),
                              DropdownMenuItem(
                                value: 'finished',
                                child: Text('Terminé'),
                              ),
                            ],
                            onChanged: (v) async {
                              await progress.setCategory(
                                widget.novel.slug,
                                v ?? '',
                              );
                              if (mounted) setState(() {});
                            },
                          ),
                        ],
                      ),
                      if (progress.history.any(
                        (h) => h['slug'] == widget.novel.slug,
                      ))
                        TextButton.icon(
                          onPressed: () {
                            final last = progress.history.firstWhere(
                              (h) => h['slug'] == widget.novel.slug,
                            );
                            final i = chapters.indexWhere(
                              (c) => c.number == last['number'],
                            );
                            if (i >= 0) openChapter(i);
                          },
                          icon: const Icon(Icons.play_arrow),
                          label: const Text('Continuer la lecture'),
                        ),
                      const SizedBox(height: 12),
                      if (linked == null)
                        FilledButton.icon(
                          onPressed: downloading ? null : addToLibrary,
                          icon: const Icon(Icons.library_add_outlined),
                          label: const Text('Ajouter à ma bibliothèque'),
                        ),
                      if (linked?.onlinePending == true)
                        const Text(
                          'Dans votre bibliothèque · chapitres non téléchargés',
                        ),
                      OutlinedButton.icon(
                        onPressed: downloading ? null : download,
                        icon: const Icon(Icons.download_outlined),
                        label: Text(
                          linked != null && !linked!.onlinePending
                              ? 'Vérifier la suite'
                              : 'Télécharger les chapitres',
                        ),
                      ),
                      if (linked != null && !linked!.onlinePending)
                        OutlinedButton.icon(
                          onPressed: downloading ? null : exportText,
                          icon: const Icon(Icons.text_snippet_outlined),
                          label: const Text('Exporter le livre en TXT'),
                        ),
                      const SizedBox(height: 16),
                      Text(
                        'Chapitres (${chapters.length})',
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                      if (chapters.length > 200)
                        Row(
                          children: [
                            TextButton(
                              onPressed: chapterPage > 0
                                  ? () => setState(() => chapterPage--)
                                  : null,
                              child: const Text('Précédent'),
                            ),
                            Text(
                              'Page ${chapterPage + 1}/${(chapters.length + 199) ~/ 200}',
                            ),
                            TextButton(
                              onPressed:
                                  (chapterPage + 1) * 200 < chapters.length
                                  ? () => setState(() => chapterPage++)
                                  : null,
                              child: const Text('Suivant'),
                            ),
                          ],
                        ),
                      if (loading) const LinearProgressIndicator(),
                    ],
                  ),
                ),
              ),
              SliverList(
                delegate: SliverChildBuilderDelegate(
                  (context, index) {
                    final actualIndex = chapterPage * 200 + index;
                    final chapter = chapters[actualIndex];
                    final isRead = progress.isRead(
                      widget.novel.slug,
                      chapter.number,
                    );
                    return ListTile(
                      leading: Checkbox(
                        value: isRead,
                        onChanged: (v) async {
                          await progress.setRead(
                            widget.novel,
                            chapter,
                            v == true,
                          );
                          if (mounted) setState(() {});
                        },
                      ),
                      title: Text(chapter.title),
                      subtitle: Text(
                        'Chapitre ${chapter.number}${isRead ? ' · Lu' : ''}',
                      ),
                      trailing: const Icon(Icons.chevron_right),
                      onTap: () => openChapter(actualIndex),
                    );
                  },
                  childCount: (chapters.length - chapterPage * 200).clamp(
                    0,
                    200,
                  ),
                ),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}

Uint8List _build(
  (OnlineNovel, List<OnlineChapter>, Map<num, List<String>>) args,
) => buildOnlineEpub(args.$1, args.$2, args.$3);

class OnlineChapterPage extends StatefulWidget {
  const OnlineChapterPage({
    super.key,
    required this.api,
    required this.novel,
    required this.chapters,
    required this.index,
    required this.library,
  });
  final Library library;
  final NovelApi api;
  final OnlineNovel novel;
  final List<OnlineChapter> chapters;
  final int index;
  @override
  State<OnlineChapterPage> createState() => _OnlineChapterPageState();
}

class _OnlineChapterPageState extends State<OnlineChapterPage> {
  late int index;
  List<String> paragraphs = [];
  bool loading = false, stale = false, offline = false, auto = false;
  String? error;
  int generation = 0;
  double fontSize = 18;
  final scroll = ScrollController();
  NovelProgress get progress => NovelProgress(widget.library.prefs);
  OnlineDownloadCache get readingCache => OnlineDownloadCache(
    Directory('${widget.library.dir.parent.path}/novel-reading-cache'),
  );

  @override
  void initState() {
    super.initState();
    index = widget.index;
    fontSize = (widget.library.prefs.getDouble('novelreader.font') ?? 18).clamp(
      14,
      32,
    );
    load();
  }

  @override
  void dispose() {
    generation++;
    scroll.dispose();
    super.dispose();
  }

  Future<void> load() async {
    final run = ++generation;
    final chapter = widget.chapters[index];
    setState(() {
      loading = true;
      error = null;
      paragraphs = [];
      offline = false;
      stale = false;
    });
    if (scroll.hasClients) scroll.jumpTo(0);
    try {
      final cache = readingCache;
      List<String>? items;
      var isStale = false, isOffline = false;
      try {
        final response = await widget.api.content(
          widget.novel.slug,
          chapter.number,
        );
        items = response.$1;
        isStale = response.$2;
        if (items.isNotEmpty && !isStale) {
          final saved = items;
          unawaited(() async {
            try {
              await cache.prepare(
                widget.novel.slug,
                widget.chapters,
                refresh: false,
              );
              await cache.save(widget.novel.slug, chapter.number, saved);
            } catch (_) {}
          }());
        }
        if (items.isEmpty)
          throw const FormatException('Ce chapitre est vide pour le moment.');
      } catch (_) {
        items = await cache.read(widget.novel.slug, chapter.number);
        if (items == null || items.isEmpty) {
          final id = widget.library.prefs.getString(
            'novelreader.book.${widget.novel.slug}',
          );
          final book = widget.library.books
              .where((b) => b.id == id)
              .firstOrNull;
          if (book != null) {
            try {
              final file = widget.library.file(book);
              if (await file.length() <= 50 * 1024 * 1024)
                items = await compute(readLocalNovelChapter, (
                  await file.readAsBytes(),
                  chapter.number,
                ));
            } catch (_) {}
          }
        }
        if (items == null || items.isEmpty) rethrow;
        isOffline = true;
      }
      if (!mounted || run != generation) return;
      setState(() {
        paragraphs = items!
            .map((s) => html.parseFragment(safeChapterHtml(s)).text ?? '')
            .toList();
        stale = isStale;
        offline = isOffline;
      });
      await progress.setRead(widget.novel, chapter, true);
    } catch (e) {
      if (mounted && run == generation) setState(() => error = _error(e));
    } finally {
      if (mounted && run == generation) setState(() => loading = false);
    }
  }

  void next({bool previous = false}) {
    if (loading ||
        (previous ? index == 0 : index + 1 >= widget.chapters.length))
      return;
    setState(() => index += previous ? -1 : 1);
    load();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: Text(widget.chapters[index].title)),
    body: Column(
      children: [
        if (loading) const LinearProgressIndicator(),
        if (offline) const Text('Chapitre lu depuis le cache de cet appareil.'),
        if (stale)
          const Text(
            'Chapitre issu du cache du service ; il peut être périmé.',
          ),
        if (error != null)
          ListTile(
            title: Text(error!),
            trailing: TextButton(
              onPressed: load,
              child: const Text('Réessayer'),
            ),
          ),
        SingleChildScrollView(
          scrollDirection: Axis.horizontal,
          child: Row(
            children: [
              IconButton(
                tooltip: 'Réduire la police',
                onPressed: () {
                  setState(() => fontSize = (fontSize - 1).clamp(14, 32));
                  widget.library.prefs.setDouble('novelreader.font', fontSize);
                },
                icon: const Icon(Icons.text_decrease),
              ),
              Text('${fontSize.round()}'),
              IconButton(
                tooltip: 'Agrandir la police',
                onPressed: () {
                  setState(() => fontSize = (fontSize + 1).clamp(14, 32));
                  widget.library.prefs.setDouble('novelreader.font', fontSize);
                },
                icon: const Icon(Icons.text_increase),
              ),
              FilterChip(
                label: const Text('Auto'),
                selected: auto,
                onSelected: (v) => setState(() => auto = v),
              ),
            ],
          ),
        ),
        Expanded(
          child: NotificationListener<ScrollEndNotification>(
            onNotification: (n) {
              if (auto && n.dragDetails != null && n.metrics.extentAfter < 30)
                next();
              return false;
            },
            child: ListView.builder(
              controller: scroll,
              padding: const EdgeInsets.all(20),
              itemCount: paragraphs.length,
              itemBuilder: (c, i) => Padding(
                padding: const EdgeInsets.only(bottom: 14),
                child: Text(
                  paragraphs[i],
                  style: TextStyle(fontSize: fontSize, height: 1.55),
                ),
              ),
            ),
          ),
        ),
        SafeArea(
          top: false,
          child: Row(
            mainAxisAlignment: MainAxisAlignment.spaceEvenly,
            children: [
              TextButton(
                onPressed: loading || index == 0
                    ? null
                    : () => next(previous: true),
                child: const Text('Précédent'),
              ),
              TextButton(
                onPressed: loading || index + 1 >= widget.chapters.length
                    ? null
                    : next,
                child: const Text('Suivant'),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}
