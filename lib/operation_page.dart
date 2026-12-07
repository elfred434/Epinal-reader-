import 'dart:async';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:crypto/crypto.dart';
import 'package:flutter_foreground_task/flutter_foreground_task.dart';
import 'background_download.dart';
import 'book_update_review.dart';
import 'novel_online.dart';
import 'storage.dart';

bool _startingJob = false;

Future<void> startNovelBackground(
  Library library,
  OnlineNovel novel, {
  required bool restart,
  Book? existing,
  bool recover = false,
}) async {
  if (_startingJob) throw const FormatException('Une opération démarre déjà.');
  _startingJob = true;
  try {
    if (!Platform.isAndroid)
      throw const FormatException(
        'Opérations en arrière-plan disponibles sur Android uniquement.',
      );
    final store = NovelJobStore(
      Directory('${library.dir.parent.path}/novel-operations'),
    );
    final old = await store.read();
    if (await FlutterForegroundTask.isRunningService ||
        (old != null && (!recover || old['state'] == 'ready'))) {
      throw const FormatException(
        'Une opération existe déjà. Ouvrez Opérations pour la finaliser, la reprendre ou l’effacer.',
      );
    }
    if (recover &&
        (old == null ||
            old['slug'] != novel.slug ||
            !{
              'queued',
              'running',
              'failed',
              'cancelled',
            }.contains(old['state']))) {
      throw const FormatException('Cette opération ne peut plus être reprise.');
    }
    final permission =
        await FlutterForegroundTask.checkNotificationPermission();
    if (permission != NotificationPermission.granted)
      await FlutterForegroundTask.requestNotificationPermission();
    await store.write(
      novelToJob(
        novel,
        refresh: existing != null && !existing.onlinePending,
        restart: restart,
        bookId: existing?.id,
      ),
    );
    final result = await FlutterForegroundTask.startService(
      serviceId: 7301,
      serviceTypes: [ForegroundServiceTypes.dataSync],
      notificationTitle: 'Téléchargement du roman',
      notificationText: 'Préparation · ${novel.title}',
      callback: novelTaskEntry,
    );
    if (result is ServiceRequestFailure) {
      final job = await store.read();
      if (job?['state'] == 'ready') return;
      if (job != null && job['state'] != 'failed')
        await store.write({
          ...job,
          'state': 'failed',
          'message': 'Le service Android n’a pas pu démarrer.',
        });
      throw const FormatException('Impossible de démarrer le service Android.');
    }
  } finally {
    _startingJob = false;
  }
}

class OperationsPage extends StatefulWidget {
  const OperationsPage({super.key, required this.library});
  final Library library;
  @override
  State<OperationsPage> createState() => _OperationsPageState();
}

class _OperationsPageState extends State<OperationsPage>
    with WidgetsBindingObserver {
  late final NovelJobStore store = NovelJobStore(
    Directory('${widget.library.dir.parent.path}/novel-operations'),
  );
  Map<String, dynamic>? job;
  bool running = false, busy = false;
  String? error;
  Timer? timer;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    refresh();
    timer = Timer.periodic(const Duration(seconds: 1), (_) => refresh());
  }

  @override
  void dispose() {
    timer?.cancel();
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) refresh();
  }

  Future<void> refresh() async {
    final current = await store.read();
    bool active = false;
    try {
      if (Platform.isAndroid)
        active = await FlutterForegroundTask.isRunningService;
    } catch (_) {}
    if (mounted)
      setState(() {
        job = current;
        running = active;
      });
  }

  Future<void> restart() async {
    if (job == null || busy || running) return;
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final existingId = job!['bookId'] as String?;
      final existing = widget.library.books
          .where((b) => b.id == existingId)
          .firstOrNull;
      if (existingId != null && existing == null)
        throw const FormatException('Le livre d’origine n’existe plus.');
      final n = OnlineNovel.fromJson(job);
      await startNovelBackground(
        widget.library,
        n,
        restart: false,
        existing: existing,
        recover: true,
      );
      await refresh();
    } catch (e) {
      if (mounted)
        setState(
          () => error = e is FormatException
              ? e.message
              : 'Impossible de reprendre.',
        );
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> discard() async {
    if (running || busy) return;
    await store.clear();
    await refresh();
  }

  Future<void> finish() async {
    if (job == null || job!['state'] != 'ready' || busy) return;
    setState(() {
      busy = true;
      error = null;
    });
    final api = NovelApi();
    try {
      final novel = OnlineNovel.fromJson(job);
      if (!await store.resultFile.exists())
        throw const FormatException(
          'Fichier préparé introuvable. Reprenez le téléchargement.',
        );
      final oldId = job!['bookId'] as String?;
      final associated = oldId == null
          ? widget.library.onlineBook(novel.slug)
          : widget.library.books.where((b) => b.id == oldId).firstOrNull;
      if (oldId != null && associated == null) {
        throw const FormatException(
          'Le livre d’origine a été retiré ; aucune modification effectuée.',
        );
      }
      if (associated?.onlinePending == true) {
        await widget.library.completePendingNovel(
          associated!,
          novel.slug,
          store.resultFile,
        );
        if (!associated.hasCover && novel.coverUrl.isNotEmpty) {
          File? cover;
          try {
            final bytes = await api.cover(novel.coverUrl);
            if (bytes != null && !associated.hasCover) {
              cover = File('${store.root.path}/cover.tmp');
              await cover.writeAsBytes(bytes, flush: true);
              if (!associated.hasCover)
                await widget.library.setCustomCover(associated, cover);
            }
          } catch (_) {
          } finally {
            if (cover != null && await cover.exists()) await cover.delete();
          }
        }
      } else if (oldId == null) {
        if (associated != null) {
          // The app may have stopped after materializing a metadata-only entry
          // but before clearing this ready operation. Accept only identical bytes.
          final current = widget.library.file(associated);
          if (associated.onlineSlug != novel.slug ||
              !await current.exists() ||
              await current.length() != await store.resultFile.length() ||
              sha256.convert(await current.readAsBytes()) !=
                  sha256.convert(await store.resultFile.readAsBytes())) {
            throw const FormatException(
              'Ce roman est déjà associé à un livre. Résultat conservé, aucune modification effectuée.',
            );
          }
        } else {
          final book = await widget.library.importFile(store.resultFile);
          await widget.library.prefs.setString(
            'novelreader.book.${novel.slug}',
            book.id,
          );
          if (!book.hasCover && novel.coverUrl.isNotEmpty) {
            File? temp;
            try {
              final bytes = await api.cover(novel.coverUrl);
              if (bytes != null && !book.hasCover) {
                temp = File('${store.root.path}/cover.tmp');
                await temp.writeAsBytes(bytes, flush: true);
                if (!book.hasCover)
                  await widget.library.setCustomCover(book, temp);
              }
            } catch (_) {
            } finally {
              if (temp != null && await temp.exists()) await temp.delete();
            }
          }
        }
      } else {
        final book = associated!;
        final comparison = await widget.library.compareUpdate(
          book,
          store.resultFile,
        );
        if (!mounted) return;
        if (comparison.added.isNotEmpty || comparison.conflicts.isNotEmpty) {
          final choices = await Navigator.push<Map<String, bool>>(
            context,
            MaterialPageRoute(
              builder: (_) => BookUpdateReview(
                bookTitle: book.title,
                comparison: comparison,
              ),
            ),
          );
          if (!mounted || choices == null) return;
          await widget.library.applyUpdate(
            book,
            store.resultFile,
            comparison,
            choices,
          );
        }
      }
      try {
        await OnlineDownloadCache(
          Directory('${widget.library.dir.parent.path}/novel-downloads'),
        ).clear(novel.slug);
      } catch (_) {}
      await store.clear();
      if (mounted) {
        await refresh();
        if (mounted)
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text('Opération finalisée dans la bibliothèque.'),
            ),
          );
      }
    } catch (e) {
      if (mounted)
        setState(
          () => error = e is FormatException
              ? e.message
              : 'Finalisation impossible. Le résultat est conservé.',
        );
    } finally {
      api.close();
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final state = job?['state'];
    final pending = state == 'queued' || state == 'running';
    final interrupted = pending && !running;
    final done = (job?['done'] as int?) ?? 0,
        total = (job?['total'] as int?) ?? 0;
    return Scaffold(
      appBar: AppBar(title: const Text('Opérations')),
      body: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          if (job == null)
            const Text('Aucune opération en cours.')
          else ...[
            Text(
              job!['title'] as String? ?? 'Roman',
              style: Theme.of(context).textTheme.titleLarge,
            ),
            const SizedBox(height: 12),
            Text(
              interrupted
                  ? 'Opération interrompue. Les chapitres déjà reçus peuvent être repris.'
                  : job!['message'] as String? ?? 'Préparation…',
            ),
            if (pending && running) ...[
              const SizedBox(height: 12),
              LinearProgressIndicator(value: total > 0 ? done / total : null),
              Text('$done / $total chapitres'),
              TextButton(
                onPressed: busy
                    ? null
                    : () => FlutterForegroundTask.sendDataToTask('cancel'),
                child: const Text('Interrompre'),
              ),
            ],
            if (state == 'ready')
              FilledButton.icon(
                onPressed: busy ? null : finish,
                icon: const Icon(Icons.done),
                label: const Text('Finaliser dans la bibliothèque'),
              ),
            if ((interrupted || state == 'failed' || state == 'cancelled') &&
                !running)
              FilledButton.icon(
                onPressed: busy ? null : restart,
                icon: const Icon(Icons.refresh),
                label: const Text('Reprendre'),
              ),
            if (!running && state != 'ready')
              TextButton(
                onPressed: busy ? null : discard,
                child: const Text('Effacer cette opération'),
              ),
            if (state == 'ready' && !running)
              TextButton(
                onPressed: busy ? null : discard,
                child: const Text('Abandonner le résultat préparé'),
              ),
            if (busy) const LinearProgressIndicator(),
          ],
          if (error != null)
            Text(
              error!,
              style: TextStyle(color: Theme.of(context).colorScheme.error),
            ),
          if (Platform.isAndroid)
            TextButton.icon(
              onPressed: () async {
                try {
                  await FlutterForegroundTask.openIgnoreBatteryOptimizationSettings();
                } catch (_) {
                  if (context.mounted)
                    ScaffoldMessenger.of(context).showSnackBar(
                      const SnackBar(
                        content: Text(
                          'Ouvrez les paramètres de batterie Android pour Épinal.',
                        ),
                      ),
                    );
                }
              },
              icon: const Icon(Icons.battery_saver_outlined),
              label: const Text('Réglages de batterie Android'),
            ),
          const SizedBox(height: 24),
          const Text(
            'Les téléchargements peuvent continuer en arrière-plan. En cas de coupure réseau, Épinal réessaie automatiquement. Android peut les interrompre ; dans ce cas, reprenez ici. Dans les réglages de batterie, autorisez Épinal à fonctionner en arrière-plan si nécessaire. Les modifications d’un livre restent soumises à votre confirmation.',
          ),
        ],
      ),
    );
  }
}
