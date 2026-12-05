import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:html/parser.dart' as html;
import 'package:path_provider/path_provider.dart';

import 'book_update_review.dart';
import 'novel_online.dart';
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
    appBar: AppBar(title: const Text('Romans en ligne')),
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
  int done = 0, total = 0;
  String get key => 'novelreader.book.${widget.novel.slug}';
  Book? get linked {
    final id = widget.library.prefs.getString(key);
    return widget.library.books.where((b) => b.id == id).firstOrNull;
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
    try {
      final (items, isStale) = await widget.api.chapters(widget.novel.slug);
      if (mounted)
        setState(() {
          chapters = items;
          stale = isStale;
        });
    } catch (e) {
      if (mounted) setState(() => error = _error(e));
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
        ),
      ),
    );
  }

  Future<void> download() async {
    if (downloading) return;
    final book = linked;
    final approved = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: Text(
          book == null ? 'Ajouter à la bibliothèque' : 'Vérifier la suite',
        ),
        content: Text(
          book == null
              ? 'Télécharger les chapitres disponibles pour créer une copie EPUB dans Épinal ? La connexion Internet et l’espace de stockage seront utilisés.'
              : 'Télécharger à nouveau les chapitres pour rechercher les ajouts et corrections ? Votre livre actuel restera intact jusqu’à votre confirmation.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(c, false),
            child: const Text('Annuler'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(c, true),
            child: const Text('Continuer'),
          ),
        ],
      ),
    );
    if (approved != true || !mounted) return;
    setState(() {
      downloading = true;
      cancel = false;
      done = 0;
      total = 0;
      error = null;
    });
    File? temp;
    try {
      final cache = OnlineDownloadCache(
        Directory('${widget.library.dir.parent.path}/novel-downloads'),
      );
      final downloader = OnlineNovelDownloader(
        widget.api,
        cache,
        pause: const Duration(milliseconds: 750),
      );
      final (items, content) = await downloader.collect(
        widget.novel.slug,
        refresh: book != null,
        cancelled: () => cancel || !mounted,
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
                      const SizedBox(height: 12),
                      FilledButton.icon(
                        onPressed: downloading ? null : download,
                        icon: const Icon(Icons.download_outlined),
                        label: Text(
                          linked == null
                              ? 'Ajouter à ma bibliothèque'
                              : 'Vérifier la suite',
                        ),
                      ),
                      const SizedBox(height: 16),
                      Text(
                        'Chapitres (${chapters.length})',
                        style: Theme.of(context).textTheme.titleLarge,
                      ),
                      if (loading) const LinearProgressIndicator(),
                    ],
                  ),
                ),
              ),
              SliverList(
                delegate: SliverChildBuilderDelegate((context, index) {
                  final chapter = chapters[index];
                  return ListTile(
                    title: Text(chapter.title),
                    subtitle: Text('Chapitre ${chapter.number}'),
                    trailing: const Icon(Icons.chevron_right),
                    onTap: () => openChapter(index),
                  );
                }, childCount: chapters.length),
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
  });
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
  bool loading = false, stale = false;
  String? error;
  int generation = 0;
  @override
  void initState() {
    super.initState();
    index = widget.index;
    load();
  }

  Future<void> load() async {
    final run = ++generation;
    setState(() {
      loading = true;
      error = null;
      paragraphs = [];
    });
    try {
      final (items, cached) = await widget.api.content(
        widget.novel.slug,
        widget.chapters[index].number,
      );
      if (mounted && run == generation)
        setState(() {
          paragraphs = items
              .map((s) => html.parseFragment(safeChapterHtml(s)).text ?? '')
              .toList();
          stale = cached;
        });
    } catch (e) {
      if (mounted && run == generation) setState(() => error = _error(e));
    } finally {
      if (mounted && run == generation) setState(() => loading = false);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: Text(widget.chapters[index].title)),
    body: Column(
      children: [
        if (loading) const LinearProgressIndicator(),
        if (stale) const Text('Chapitre issu du cache ; il peut être périmé.'),
        if (error != null)
          ListTile(
            title: Text(error!),
            trailing: TextButton(
              onPressed: load,
              child: const Text('Réessayer'),
            ),
          ),
        Expanded(
          child: ListView.builder(
            padding: const EdgeInsets.all(20),
            itemCount: paragraphs.length,
            itemBuilder: (c, i) => Padding(
              padding: const EdgeInsets.only(bottom: 14),
              child: Text(
                paragraphs[i],
                style: const TextStyle(fontSize: 18, height: 1.55),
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
                    : () {
                        index--;
                        load();
                      },
                child: const Text('Précédent'),
              ),
              TextButton(
                onPressed: loading || index + 1 >= widget.chapters.length
                    ? null
                    : () {
                        index++;
                        load();
                      },
                child: const Text('Suivant'),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}
