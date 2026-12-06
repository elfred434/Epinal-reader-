import 'dart:io';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'reader.dart';
import 'book_update_review.dart';
import 'book_export.dart';
import 'position_transfer.dart';
import 'position_transfer_dialogs.dart';
import 'book_picker.dart';
import 'novel_online_page.dart';
import 'operation_page.dart';
import 'background_download.dart';
import 'categories.dart';
import 'storage.dart';
import 'settings_page.dart';
import 'update.dart';

void main() async {
  WidgetsFlutterBinding.ensureInitialized();
  if (Platform.isAndroid) initNovelBackground();
  final library = Library();
  await library.init();
  runApp(Epinal(library: library));
}

class Epinal extends StatefulWidget {
  final Library library;
  const Epinal({super.key, required this.library});
  @override
  State<Epinal> createState() => _EpinalState();
}

class _EpinalState extends State<Epinal> {
  late String mode;
  @override
  void initState() {
    super.initState();
    mode = widget.library.prefs.getString('app.appearance') ?? 'light';
    if (!['light', 'dark', 'comfort'].contains(mode)) mode = 'light';
  }

  void setMode(String value) {
    setState(() => mode = value);
    widget.library.prefs.setString('app.appearance', value);
    // A global appearance choice also gives books the matching reading palette.
    widget.library.prefs.setInt(
      'reader.theme',
      value == 'dark'
          ? 2
          : value == 'comfort'
          ? 3
          : 0,
    );
  }

  @override
  Widget build(BuildContext context) {
    final dark = mode == 'dark';
    final comfort = mode == 'comfort';
    final scheme = ColorScheme.fromSeed(
      seedColor: const Color(0xff526d55),
      brightness: dark ? Brightness.dark : Brightness.light,
      surface: dark
          ? const Color(0xff151c18)
          : comfort
          ? const Color(0xffeee9d8)
          : const Color(0xfff7f7f2),
    );
    return MaterialApp(
      title: 'Épinal',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        colorScheme: scheme,
        scaffoldBackgroundColor: scheme.surface,
        useMaterial3: true,
      ),
      home: Shelf(
        library: widget.library,
        appearance: mode,
        onAppearance: setMode,
      ),
    );
  }
}

class Shelf extends StatefulWidget {
  final Library library;
  final String appearance;
  final ValueChanged<String> onAppearance;
  final bool novelOnly;
  const Shelf({
    super.key,
    required this.library,
    required this.appearance,
    required this.onAppearance,
    this.novelOnly = false,
  });
  @override
  State<Shelf> createState() => _ShelfState();
}

class _ShelfState extends State<Shelf> with WidgetsBindingObserver {
  String query = '';
  final searchInput = TextEditingController();
  String? selectedCategory; // null = all, empty string = unclassified.
  bool busy = false, checking = false, waitingPermission = false;
  late bool gridView;
  AppUpdate? available;
  Library get library => widget.library;
  List<Book> get shelfBooks =>
      widget.novelOnly ? library.novelReaderBooks : library.books;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    gridView = library.prefs.getBool('library.grid') ?? false;
    if (!widget.novelOnly) {
      WidgetsBinding.instance.addPostFrameCallback(
        (_) => checkUpdate(quiet: true),
      );
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    searchInput.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && waitingPermission) {
      waitingPermission = false;
      installUpdate();
    }
  }

  void snack(String value) {
    if (mounted)
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text(value)));
  }

  Future<Book?> chooseBookForUpdate() => showDialog<Book>(
    context: context,
    builder: (_) => BookPickerDialog(
      books: library.books.where((book) => !book.onlinePending).toList(),
    ),
  );

  Future<void> importBook() async {
    final choice = await showModalBottomSheet<String>(
      context: context,
      showDragHandle: true,
      builder: (c) => SafeArea(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            ListTile(
              leading: const Icon(Icons.library_add_outlined),
              title: const Text('Ajouter un nouveau livre'),
              onTap: () => Navigator.pop(c, 'new'),
            ),
            ListTile(
              leading: const Icon(Icons.library_add_check_outlined),
              title: const Text('Ajouter la suite d’un livre'),
              subtitle: const Text('Comparer avec un livre de la bibliothèque'),
              onTap: () => Navigator.pop(c, 'update'),
            ),
          ],
        ),
      ),
    );
    if (!mounted || choice == null) return;
    if (choice == 'update') {
      final book = await chooseBookForUpdate();
      if (book != null && mounted) await importBookUpdate(book);
      return;
    }
    try {
      final result = await FilePicker.platform.pickFiles(
        type: FileType.custom,
        allowedExtensions: ['epub'],
      );
      if (result == null || result.files.single.path == null || !mounted)
        return;
      setState(() => busy = true);
      final before = library.books.length;
      await library.importFile(File(result.files.single.path!));
      if (mounted) {
        setState(() {});
        snack(
          before == library.books.length
              ? 'Ce livre est déjà dans votre bibliothèque.'
              : 'Livre ajouté à votre bibliothèque.',
        );
      }
    } catch (_) {
      snack(
        'Import impossible. Vérifiez que le fichier est un EPUB valide et sans DRM.',
      );
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> importBookUpdate(Book book) async {
    if (busy) return;
    try {
      final picked = await FilePicker.platform.pickFiles(
        type: FileType.custom,
        allowedExtensions: ['epub'],
      );
      final path = picked?.files.single.path;
      if (path == null || !mounted) return;
      setState(() => busy = true);
      final source = File(path);
      final comparison = await library.compareUpdate(book, source);
      if (!mounted) return;
      setState(() => busy = false);
      if (comparison.added.isEmpty && comparison.conflicts.isEmpty) {
        snack('Aucune nouvelle section ou modification détectée.');
        return;
      }
      final decisions = await Navigator.push<Map<String, bool>>(
        context,
        MaterialPageRoute(
          builder: (_) =>
              BookUpdateReview(bookTitle: book.title, comparison: comparison),
        ),
      );
      if (!mounted || decisions == null) return;
      setState(() => busy = true);
      await library.applyUpdate(book, source, comparison, decisions);
      if (mounted) setState(() {});
      snack('Suite ajoutée. Votre version précédente reste disponible.');
    } catch (e) {
      snack(
        e is FormatException
            ? e.message
            : 'Comparaison impossible. Vérifiez que les fichiers EPUB sont valides et sans DRM.',
      );
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> restoreBookEdition(Book book) async {
    if (!await library.previousEdition(book).exists()) {
      snack('Aucune version précédente disponible.');
      return;
    }
    if (!mounted) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: const Text('Rétablir la version précédente ?'),
        content: const Text(
          'La dernière suite ajoutée ne sera plus dans le livre. La position précédente sera rétablie. Les annotations restent enregistrées, mais celles ajoutées dans la suite pourraient ne plus correspondre.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(c, false),
            child: const Text('Annuler'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(c, true),
            child: const Text('Rétablir'),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    setState(() => busy = true);
    try {
      await library.restorePreviousEdition(book);
      if (mounted) setState(() {});
      snack('Version précédente rétablie.');
    } catch (e) {
      snack(e is FormatException ? e.message : 'Restauration impossible.');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> checkUpdate({bool quiet = false}) async {
    if (checking) return;
    checking = true;
    try {
      final update = await Updater.check();
      if (!mounted) return;
      if (update == null) {
        if (!quiet) snack('Vous disposez de la dernière version publiée.');
        return;
      }
      available = update;
      final yes = await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          title: const Text('Mise à jour disponible'),
          content: Text(
            'La version ${update.version} est disponible. Elle conserve votre bibliothèque et remplace la version installée après votre confirmation Android.',
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, false),
              child: const Text('Plus tard'),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(context, true),
              child: const Text('Mettre à jour'),
            ),
          ],
        ),
      );
      if (yes == true && mounted) {
        await downloadUpdate(update);
      }
    } catch (e) {
      if (!quiet) snack('Vérification impossible : $e');
    } finally {
      checking = false;
    }
  }

  Future<void> downloadUpdate(AppUpdate update) async {
    if (!mounted) return;
    setState(() => busy = true);
    try {
      await Updater.download(update);
      if (mounted) await installUpdate();
    } catch (e) {
      snack('Mise à jour impossible : $e');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> installUpdate() async {
    try {
      final result = await Updater.install();
      if (result == 'permission') {
        waitingPermission = true;
        snack(
          'Autorisez Épinal à installer les mises à jour, puis revenez dans l’application.',
        );
      }
    } catch (e) {
      snack('Installation impossible : $e');
    }
  }

  Future<void> remove(Book b) async {
    final yes = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
        title: const Text('Retirer ce livre ?'),
        content: const Text(
          'Le livre et ses annotations seront retirés de l’application. Le fichier d’origine ne sera pas supprimé.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(c, false),
            child: const Text('Annuler'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(c, true),
            child: const Text('Retirer'),
          ),
        ],
      ),
    );
    if (yes == true) {
      await library.remove(b);
      if (mounted) setState(() {});
    }
  }

  Future<void> openSettings() async {
    await Navigator.push(
      context,
      MaterialPageRoute(
        builder: (_) => SettingsPage(
          library: library,
          appearance: widget.appearance,
          onAppearance: widget.onAppearance,
          onCheckUpdate: () => checkUpdate(),
        ),
      ),
    );
    if (mounted)
      setState(() {
        if (selectedCategory != null &&
            selectedCategory!.isNotEmpty &&
            !library.categories.contains(selectedCategory))
          selectedCategory = null;
      });
  }

  Future<void> setView(bool grid) async {
    setState(() => gridView = grid);
    await library.prefs.setBool('library.grid', grid);
  }

  Future<void> transferPosition(Book book) async {
    if (busy) return;
    final choice = await showModalBottomSheet<String>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (c) => SafeArea(
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const ListTile(
                title: Text(
                  'Transférer la position',
                  style: TextStyle(fontWeight: FontWeight.bold),
                ),
                subtitle: Text(
                  'Pour la même édition EPUB sur les deux appareils.',
                ),
              ),
              ListTile(
                leading: const Icon(Icons.upload_outlined),
                title: const Text('Créer un code'),
                subtitle: const Text('Envoyer ma position à un autre appareil'),
                onTap: () => Navigator.pop(c, 'send'),
              ),
              ListTile(
                leading: const Icon(Icons.download_outlined),
                title: const Text('Recevoir un code'),
                subtitle: const Text('Reprendre une position reçue'),
                onTap: () => Navigator.pop(c, 'receive'),
              ),
            ],
          ),
        ),
      ),
    );
    if (!mounted || choice == null) return;
    if (choice == 'send') {
      setState(() => busy = true);
      String? code;
      try {
        code = await createReadingPositionCode(library, book);
      } catch (e) {
        snack(
          e is FormatException ? e.message : 'Impossible de créer le code.',
        );
      } finally {
        if (mounted) setState(() => busy = false);
      }
      if (!mounted || code == null) return;
      final copied = await showDialog<bool>(
        context: context,
        builder: (_) => PositionCodeDialog(code: code!),
      );
      if (copied == true) snack('Code copié. Envoyez-le à l’autre appareil.');
    } else {
      final input = await showDialog<String>(
        context: context,
        builder: (_) => const PositionImportDialog(),
      );
      if (!mounted || input == null) return;
      setState(() => busy = true);
      try {
        await applyReadingPositionCode(library, book, input);
        if (mounted) setState(() {});
        snack('Position reçue. Ouvrez le livre pour reprendre la lecture.');
      } catch (e) {
        snack(
          e is FormatException ? e.message : 'Impossible d’appliquer ce code.',
        );
      } finally {
        if (mounted) setState(() => busy = false);
      }
    }
  }

  Future<void> exportCurrentBook(Book book) async {
    if (busy) return;
    setState(() => busy = true);
    try {
      final saved = await exportBook(library, book);
      if (saved) snack('Livre EPUB exporté.');
    } catch (e) {
      snack(
        e is FormatException
            ? e.message
            : 'Export impossible. Vérifiez l’espace disponible et réessayez. Un fichier incomplet peut rester dans le dossier choisi.',
      );
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> chooseCover(Book book) async {
    try {
      final result = await FilePicker.platform.pickFiles(
        type: FileType.custom,
        allowedExtensions: ['jpg', 'jpeg', 'png', 'webp'],
      );
      final path = result?.files.single.path;
      if (path == null || !mounted) return;
      setState(() => busy = true);
      await library.setCustomCover(book, File(path));
      await FileImage(library.cover(book)).evict();
      if (mounted) setState(() {});
      snack('Couverture mise à jour.');
    } catch (e) {
      snack(
        e is FormatException
            ? e.message
            : 'Impossible de lire cette image. Choisissez un JPG, PNG ou WebP valide.',
      );
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> restoreCover(Book book) async {
    if (mounted) setState(() => busy = true);
    try {
      await library.restoreOriginalCover(book);
      await FileImage(library.cover(book)).evict();
      if (mounted) setState(() {});
      snack(
        book.hasCover
            ? 'Couverture originale restaurée.'
            : 'Aucune couverture dans ce livre.',
      );
    } catch (_) {
      snack('Impossible de restaurer la couverture de ce livre.');
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> classify(Book book) async {
    await classifyBook(context, library, book);
    if (mounted) setState(() {});
  }

  Future<void> openBook(Book book) async {
    if (busy) return;
    if (book.onlinePending && book.onlineSlug != null) {
      await Navigator.push(
        context,
        MaterialPageRoute<void>(
          builder: (_) => PendingNovelPage(library: library, book: book),
        ),
      );
      if (mounted) setState(() {});
      return;
    }
    await library.prefs.setString('library.lastOpened', book.id);
    if (!mounted) return;
    await Navigator.push(
      context,
      MaterialPageRoute(
        builder: (_) => Reader(library: library, book: book),
      ),
    );
    if (mounted) setState(() {});
  }

  Widget coverFor(Book book, {required double width, required double height}) {
    Widget fallback() => Container(
      width: width,
      height: height,
      color: const Color(0xff526d55),
      child: const Icon(
        Icons.menu_book_rounded,
        color: Colors.white70,
        size: 30,
      ),
    );
    return ClipRRect(
      borderRadius: BorderRadius.circular(8),
      child: book.hasCover
          ? Image.file(
              library.cover(book),
              width: width,
              height: height,
              fit: BoxFit.cover,
              errorBuilder: (_, _, _) => fallback(),
            )
          : fallback(),
    );
  }

  Widget bookMenu(Book book) => PopupMenuButton<String>(
    tooltip: 'Options du livre',
    enabled: !busy,
    onSelected: (value) {
      switch (value) {
        case 'openOnline':
          openBook(book);
        case 'updateBook':
          importBookUpdate(book);
        case 'exportBook':
          exportCurrentBook(book);
        case 'transferPosition':
          transferPosition(book);
        case 'restoreEdition':
          restoreBookEdition(book);
        case 'cover':
          chooseCover(book);
        case 'restore':
          restoreCover(book);
        case 'classify':
          classify(book);
        case 'remove':
          remove(book);
      }
    },
    itemBuilder: (_) => [
      if (book.onlinePending)
        const PopupMenuItem(
          value: 'openOnline',
          child: Text('Télécharger les chapitres'),
        ),
      if (!book.onlinePending) ...const [
        PopupMenuItem(value: 'updateBook', child: Text('Ajouter la suite')),
        PopupMenuItem(
          value: 'exportBook',
          child: Text('Exporter le livre EPUB'),
        ),
        PopupMenuItem(
          value: 'transferPosition',
          child: Text('Transférer la position'),
        ),
        PopupMenuItem(
          value: 'restoreEdition',
          child: Text('Rétablir la version précédente'),
        ),
      ],
      const PopupMenuItem(
        value: 'cover',
        child: Text('Choisir une image de couverture'),
      ),
      if (!book.onlinePending)
        const PopupMenuItem(
          value: 'restore',
          child: Text('Restaurer la couverture EPUB'),
        ),
      const PopupMenuItem(
        value: 'classify',
        child: Text('Classer dans des catégories'),
      ),
      const PopupMenuItem(value: 'remove', child: Text('Retirer le livre')),
    ],
  );

  Widget listItem(Book b) {
    final scheme = Theme.of(context).colorScheme;
    return Card(
      color: scheme.surfaceContainerLow,
      elevation: 0,
      margin: const EdgeInsets.only(bottom: 10),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
      child: InkWell(
        borderRadius: BorderRadius.circular(16),
        onTap: busy ? null : () => openBook(b),
        child: Padding(
          padding: const EdgeInsets.all(12),
          child: Row(
            children: [
              coverFor(b, width: 62, height: 86),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      b.title,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        fontSize: 16,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      b.author.isEmpty ? 'Auteur inconnu' : b.author,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(color: scheme.onSurfaceVariant),
                    ),
                    if (b.categories.isNotEmpty)
                      Text(
                        b.categories.join(' · '),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(color: scheme.primary, fontSize: 11),
                      ),
                    const SizedBox(height: 7),
                    if (b.cfi != null) ...[
                      ClipRRect(
                        borderRadius: BorderRadius.circular(4),
                        child: LinearProgressIndicator(
                          value: b.progress.clamp(0, 1),
                          minHeight: 3,
                          semanticsLabel: 'Progression de lecture',
                        ),
                      ),
                      const SizedBox(height: 5),
                    ],
                    Text(
                      b.onlinePending
                          ? 'CHAPITRES NON TÉLÉCHARGÉS'
                          : b.cfi == null
                          ? 'À LIRE'
                          : '${(b.progress * 100).round()} % LU',
                      style: TextStyle(
                        color: scheme.primary,
                        fontSize: 10,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                  ],
                ),
              ),
              bookMenu(b),
            ],
          ),
        ),
      ),
    );
  }

  Widget gridItem(Book b) {
    final scheme = Theme.of(context).colorScheme;
    return Card(
      color: scheme.surfaceContainerLow,
      elevation: 0,
      margin: EdgeInsets.zero,
      clipBehavior: Clip.antiAlias,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
      child: InkWell(
        onTap: busy ? null : () => openBook(b),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              child: Stack(
                fit: StackFit.expand,
                children: [
                  Padding(
                    padding: const EdgeInsets.fromLTRB(10, 10, 10, 0),
                    child: coverFor(
                      b,
                      width: double.infinity,
                      height: double.infinity,
                    ),
                  ),
                  Positioned(
                    right: 5,
                    top: 5,
                    child: Container(
                      decoration: BoxDecoration(
                        color: scheme.surface.withValues(alpha: .9),
                        shape: BoxShape.circle,
                      ),
                      child: bookMenu(b),
                    ),
                  ),
                ],
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(12, 8, 12, 12),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    b.title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(fontWeight: FontWeight.bold),
                  ),
                  const SizedBox(height: 3),
                  Text(
                    b.author.isEmpty ? 'Auteur inconnu' : b.author,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      color: scheme.onSurfaceVariant,
                      fontSize: 12,
                    ),
                  ),
                  const SizedBox(height: 5),
                  if (b.cfi != null) ...[
                    ClipRRect(
                      borderRadius: BorderRadius.circular(4),
                      child: LinearProgressIndicator(
                        value: b.progress.clamp(0, 1),
                        minHeight: 3,
                        semanticsLabel: 'Progression de lecture',
                      ),
                    ),
                    const SizedBox(height: 4),
                  ],
                  Text(
                    b.onlinePending
                        ? 'NON TÉLÉCHARGÉ'
                        : b.cfi == null
                        ? 'À LIRE'
                        : '${(b.progress * 100).round()} % LU',
                    style: TextStyle(
                      color: scheme.primary,
                      fontSize: 10,
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _header(ColorScheme scheme) => Container(
    width: double.infinity,
    color: const Color(0xff1d2b22),
    padding: const EdgeInsets.fromLTRB(20, 12, 16, 20),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            if (widget.novelOnly)
              IconButton(
                tooltip: 'Retour à la bibliothèque',
                color: Colors.white,
                onPressed: () => Navigator.pop(context),
                icon: const Icon(Icons.arrow_back),
              ),
            const Expanded(
              child: Text(
                bool.fromEnvironment('EPINAL_PREVIEW')
                    ? 'ÉPINAL TEST  /  LECTEUR EPUB'
                    : 'ÉPINAL  /  LECTEUR EPUB',
                style: TextStyle(
                  color: Color(0xffb2c8ad),
                  fontSize: 11,
                  letterSpacing: 1.6,
                  fontWeight: FontWeight.bold,
                ),
              ),
            ),
            IconButton(
              tooltip: 'Paramètres',
              color: Colors.white,
              onPressed: openSettings,
              icon: const Icon(Icons.settings_outlined),
            ),
          ],
        ),
        Text(
          widget.novelOnly ? 'Romans importés' : 'Votre bibliothèque',
          style: const TextStyle(
            color: Colors.white,
            fontSize: 26,
            fontWeight: FontWeight.w700,
          ),
        ),
        const SizedBox(height: 4),
        Text(
          widget.novelOnly
              ? 'Vos romans ajoutés depuis Novel Readers.'
              : 'Tous vos livres, au même endroit.',
          style: const TextStyle(color: Color(0xffd6e2d3), height: 1.3),
        ),
        const SizedBox(height: 16),
        Wrap(
          spacing: 10,
          runSpacing: 8,
          children: [
            if (!widget.novelOnly)
              FilledButton.icon(
                onPressed: busy ? null : importBook,
                style: FilledButton.styleFrom(
                  backgroundColor: const Color(0xffe0eadb),
                  foregroundColor: const Color(0xff1d2b22),
                ),
                icon: const Icon(Icons.add),
                label: const Text('Importer'),
              ),
            if (!widget.novelOnly)
              OutlinedButton.icon(
                onPressed: busy
                    ? null
                    : () async {
                        await Navigator.push(
                          context,
                          MaterialPageRoute<void>(
                            builder: (_) => Shelf(
                              library: library,
                              appearance: widget.appearance,
                              onAppearance: widget.onAppearance,
                              novelOnly: true,
                            ),
                          ),
                        );
                        if (mounted) setState(() {});
                      },
                style: OutlinedButton.styleFrom(
                  foregroundColor: Colors.white,
                  side: const BorderSide(color: Color(0xffb2c8ad)),
                ),
                icon: const Icon(Icons.collections_bookmark_outlined),
                label: const Text('Romans importés'),
              ),
            if (Platform.isAndroid)
              OutlinedButton.icon(
                onPressed: busy
                    ? null
                    : () async {
                        await Navigator.push(
                          context,
                          MaterialPageRoute<void>(
                            builder: (_) => OperationsPage(library: library),
                          ),
                        );
                        if (mounted) setState(() {});
                      },
                style: OutlinedButton.styleFrom(
                  foregroundColor: Colors.white,
                  side: const BorderSide(color: Color(0xffb2c8ad)),
                ),
                icon: const Icon(Icons.downloading),
                label: const Text('Opérations'),
              ),
            OutlinedButton.icon(
              onPressed: busy
                  ? null
                  : () async {
                      await Navigator.push(
                        context,
                        MaterialPageRoute<void>(
                          builder: (_) => NovelOnlinePage(library: library),
                        ),
                      );
                      if (mounted) setState(() {});
                    },
              style: OutlinedButton.styleFrom(
                foregroundColor: Colors.white,
                side: const BorderSide(color: Color(0xffb2c8ad)),
              ),
              icon: const Icon(Icons.public),
              label: const Text('Romans en ligne'),
            ),
          ],
        ),
      ],
    ),
  );

  Widget _emptyState(ColorScheme scheme) => Padding(
    padding: const EdgeInsets.fromLTRB(20, 24, 20, 40),
    child: Container(
      width: double.infinity,
      padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 32),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerLow,
        borderRadius: BorderRadius.circular(18),
        border: Border.all(color: scheme.outlineVariant),
      ),
      child: Column(
        children: [
          Icon(
            shelfBooks.isEmpty
                ? Icons.menu_book_outlined
                : Icons.search_off_outlined,
            size: 40,
            color: scheme.primary,
          ),
          const SizedBox(height: 14),
          Text(
            shelfBooks.isEmpty
                ? (widget.novelOnly
                      ? 'Aucun roman importé'
                      : 'Votre bibliothèque est vide')
                : 'Aucun livre trouvé',
            textAlign: TextAlign.center,
            style: Theme.of(
              context,
            ).textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold),
          ),
          const SizedBox(height: 8),
          Text(
            shelfBooks.isEmpty
                ? (widget.novelOnly
                      ? 'Ajoutez un roman depuis « Romans en ligne » pour le retrouver ici.'
                      : 'Touchez « Importer » pour choisir un fichier EPUB sur votre appareil.')
                : 'Essayez un autre titre ou retirez vos filtres.',
            textAlign: TextAlign.center,
            style: TextStyle(color: scheme.onSurfaceVariant, height: 1.4),
          ),
          if (shelfBooks.isNotEmpty &&
              (query.isNotEmpty || selectedCategory != null))
            TextButton(
              onPressed: () {
                searchInput.clear();
                setState(() {
                  query = '';
                  selectedCategory = null;
                });
              },
              child: const Text('Effacer les filtres'),
            ),
        ],
      ),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final items = shelfBooks
        .where(
          (b) =>
              selectedCategory == null ||
              (selectedCategory == ''
                  ? b.categories.isEmpty
                  : b.categories.contains(selectedCategory)),
        )
        .where(
          (b) => '${b.title} ${b.author}'.toLowerCase().contains(
            query.trim().toLowerCase(),
          ),
        )
        .toList();
    final recentId = library.prefs.getString('library.lastOpened');
    final recent = shelfBooks.where((b) => b.id == recentId).firstOrNull;
    return Scaffold(
      backgroundColor: scheme.surface,
      body: SafeArea(
        child: LayoutBuilder(
          builder: (context, constraints) {
            final scale = MediaQuery.textScalerOf(
              context,
            ).scale(1).clamp(1.0, 3.0);
            final columns = scale > 1.5 && constraints.maxWidth < 500
                ? 1
                : constraints.maxWidth >= 1000
                ? 5
                : constraints.maxWidth >= 700
                ? 4
                : constraints.maxWidth >= 500
                ? 3
                : 2;
            final width =
                (constraints.maxWidth - 40 - (columns - 1) * 12) / columns;
            return CustomScrollView(
              key: PageStorageKey(
                widget.novelOnly ? 'novel-shelf-scroll' : 'shelf-scroll',
              ),
              slivers: [
                SliverToBoxAdapter(child: _header(scheme)),
                if (busy)
                  const SliverToBoxAdapter(child: LinearProgressIndicator()),
                if (recent != null && query.isEmpty && selectedCategory == null)
                  SliverToBoxAdapter(
                    child: Padding(
                      padding: const EdgeInsets.fromLTRB(20, 18, 20, 0),
                      child: Card(
                        color: scheme.primaryContainer,
                        elevation: 0,
                        margin: EdgeInsets.zero,
                        child: ListTile(
                          leading: Icon(
                            Icons.play_circle_outline,
                            color: scheme.onPrimaryContainer,
                            size: 32,
                          ),
                          title: Text(
                            'Reprendre la lecture',
                            style: TextStyle(
                              color: scheme.onPrimaryContainer,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          subtitle: Text(
                            recent.title,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(color: scheme.onPrimaryContainer),
                          ),
                          trailing: Icon(
                            Icons.chevron_right,
                            color: scheme.onPrimaryContainer,
                          ),
                          onTap: busy ? null : () => openBook(recent),
                        ),
                      ),
                    ),
                  ),
                SliverToBoxAdapter(
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(20, 20, 20, 8),
                    child: TextField(
                      controller: searchInput,
                      onChanged: (value) => setState(() => query = value),
                      textInputAction: TextInputAction.search,
                      decoration: InputDecoration(
                        labelText: 'Rechercher dans la bibliothèque',
                        hintText: 'Titre ou auteur',
                        prefixIcon: const Icon(Icons.search),
                        suffixIcon: query.isEmpty
                            ? null
                            : IconButton(
                                tooltip: 'Effacer la recherche',
                                onPressed: () {
                                  searchInput.clear();
                                  setState(() => query = '');
                                },
                                icon: const Icon(Icons.close),
                              ),
                        filled: true,
                        fillColor: scheme.surfaceContainerLow,
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(14),
                          borderSide: BorderSide.none,
                        ),
                      ),
                    ),
                  ),
                ),
                SliverToBoxAdapter(
                  child: SizedBox(
                    height: (58 * scale).clamp(58.0, 100.0),
                    child: ListView(
                      scrollDirection: Axis.horizontal,
                      padding: const EdgeInsets.fromLTRB(20, 4, 20, 4),
                      children: [
                        Padding(
                          padding: const EdgeInsets.only(right: 6),
                          child: ChoiceChip(
                            label: const Text('Tous'),
                            selected: selectedCategory == null,
                            onSelected: (_) =>
                                setState(() => selectedCategory = null),
                          ),
                        ),
                        Padding(
                          padding: const EdgeInsets.only(right: 6),
                          child: ChoiceChip(
                            label: const Text('Sans catégorie'),
                            selected: selectedCategory == '',
                            onSelected: (_) =>
                                setState(() => selectedCategory = ''),
                          ),
                        ),
                        for (final category in library.categories)
                          Padding(
                            padding: const EdgeInsets.only(right: 6),
                            child: ChoiceChip(
                              label: Text(category),
                              selected: selectedCategory == category,
                              onSelected: (_) =>
                                  setState(() => selectedCategory = category),
                            ),
                          ),
                      ],
                    ),
                  ),
                ),
                SliverToBoxAdapter(
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(20, 4, 12, 4),
                    child: Row(
                      children: [
                        Expanded(
                          child: Text(
                            '${items.length} livre${items.length > 1 ? 's' : ''}',
                            style: TextStyle(
                              color: scheme.onSurfaceVariant,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                        IconButton(
                          tooltip: 'Vue liste',
                          isSelected: !gridView,
                          onPressed: () => setView(false),
                          icon: const Icon(Icons.view_list_outlined),
                          selectedIcon: const Icon(Icons.view_list),
                        ),
                        IconButton(
                          tooltip: 'Vue cartes',
                          isSelected: gridView,
                          onPressed: () => setView(true),
                          icon: const Icon(Icons.grid_view_outlined),
                          selectedIcon: const Icon(Icons.grid_view),
                        ),
                      ],
                    ),
                  ),
                ),
                if (items.isEmpty)
                  SliverToBoxAdapter(child: _emptyState(scheme))
                else if (gridView)
                  SliverPadding(
                    padding: const EdgeInsets.fromLTRB(20, 4, 20, 32),
                    sliver: SliverGrid(
                      delegate: SliverChildBuilderDelegate(
                        (context, index) => gridItem(items[index]),
                        childCount: items.length,
                      ),
                      gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
                        crossAxisCount: columns,
                        crossAxisSpacing: 12,
                        mainAxisSpacing: 12,
                        mainAxisExtent: width * 1.15 + 100 * scale,
                      ),
                    ),
                  )
                else
                  SliverPadding(
                    padding: const EdgeInsets.fromLTRB(20, 4, 20, 32),
                    sliver: SliverList(
                      delegate: SliverChildBuilderDelegate(
                        (context, index) => listItem(items[index]),
                        childCount: items.length,
                      ),
                    ),
                  ),
              ],
            );
          },
        ),
      ),
    );
  }
}
