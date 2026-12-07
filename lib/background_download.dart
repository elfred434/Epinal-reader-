import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:ui';

import 'package:flutter/foundation.dart';
import 'package:flutter_foreground_task/flutter_foreground_task.dart';
import 'package:flutter_local_notifications/flutter_local_notifications.dart';
import 'package:path_provider/path_provider.dart';
import 'novel_online.dart';

/// A single durable operation. The complete edition is staged privately until
/// the user returns; no existing book is altered in the background.
class NovelJobStore {
  NovelJobStore(this.root);
  final Directory root;
  File get statusFile => File('${root.path}/status.json');
  File get resultFile => File('${root.path}/result.epub');
  Future<Map<String, dynamic>?> read() async {
    try {
      if (!await statusFile.exists() || await statusFile.length() > 100000)
        return null;
      final value = jsonDecode(await statusFile.readAsString());
      return value is Map<String, dynamic> ? value : null;
    } catch (_) {
      return null;
    }
  }

  Future<void> write(Map<String, dynamic> value) async {
    await root.create(recursive: true);
    final stage = File('${root.path}/status.tmp');
    await stage.writeAsString(jsonEncode(value), flush: true);
    await stage.rename(statusFile.path);
  }

  Future<void> clear() async {
    if (await resultFile.exists()) await resultFile.delete();
    if (await statusFile.exists()) await statusFile.delete();
  }
}

Map<String, dynamic> novelToJob(
  OnlineNovel n, {
  required bool refresh,
  required bool restart,
  String? bookId,
}) => {
  'state': 'queued',
  'slug': n.slug,
  'title': n.title,
  'author': n.author,
  'description': n.description,
  'coverImageUrl': n.coverUrl,
  'chapterCount': n.chapterCount,
  'refresh': refresh,
  'restart': restart,
  'bookId': bookId,
  'done': 0,
  'total': 0,
};

/// The transfer engine is testable without an Android service. Files already
/// saved in the staging cache are reused after interruption.
Future<void> runNovelJob({
  required NovelApi api,
  required NovelJobStore store,
  required Directory downloads,
  required Map<String, dynamic> job,
  required bool Function() cancelled,
  void Function(int, int)? progress,
  void Function(String)? onWaiting,
  void Function()? onResumed,
}) async {
  final novel = OnlineNovel.fromJson(job);
  final cache = OnlineDownloadCache(downloads);
  if (job['restart'] == true) await cache.clear(novel.slug);
  final downloader = OnlineNovelDownloader(
    api,
    cache,
    pause: const Duration(milliseconds: 750),
    maxParallel: 12,
  );
  final (chapters, content) = await downloader.collect(
    novel.slug,
    refresh: job['refresh'] == true,
    cancelled: cancelled,
    onProgress: progress,
    onWaiting: onWaiting,
    onResumed: onResumed,
  );
  if (cancelled()) throw const FormatException('Opération interrompue.');
  final bytes = await compute(_buildJobEpub, (novel, chapters, content));
  if (cancelled()) throw const FormatException('Opération interrompue.');
  await store.root.create(recursive: true);
  final temp = File('${store.root.path}/result.tmp');
  try {
    await temp.writeAsBytes(bytes, flush: true);
    if (cancelled()) throw const FormatException('Opération interrompue.');
    await temp.rename(store.resultFile.path);
  } finally {
    if (await temp.exists()) await temp.delete();
  }
}

Uint8List _buildJobEpub(
  (OnlineNovel, List<OnlineChapter>, Map<num, List<String>>) input,
) => buildOnlineEpub(input.$1, input.$2, input.$3);

@pragma('vm:entry-point')
void novelTaskEntry() {
  FlutterForegroundTask.setTaskHandler(NovelDownloadTask());
}

class NovelDownloadTask extends TaskHandler {
  bool cancelled = false;
  Future<void> pending = Future.value();
  @override
  Future<void> onStart(DateTime timestamp, TaskStarter starter) async {
    DartPluginRegistrant.ensureInitialized();
    final root = await getApplicationDocumentsDirectory();
    final store = NovelJobStore(Directory('${root.path}/novel-operations'));
    final job = await store.read();
    if (job == null ||
        (job['state'] != 'queued' && job['state'] != 'running')) {
      await FlutterForegroundTask.stopService();
      return;
    }
    final api = NovelApi();
    Future<void> update(Map<String, dynamic> patch) async {
      job.addAll(patch);
      final snapshot = Map<String, dynamic>.from(job);
      pending = pending.then((_) => store.write(snapshot));
      await pending;
      FlutterForegroundTask.sendDataToMain(snapshot);
    }

    try {
      // A restart request must clear the old cache once, not on every OS restart.
      if (job['restart'] == true) {
        final novel = OnlineNovel.fromJson(job);
        await OnlineDownloadCache(
          Directory('${root.path}/novel-downloads'),
        ).clear(novel.slug);
        await update({'restart': false});
      }
      await update({'state': 'running', 'message': 'Téléchargement en cours'});
      await runNovelJob(
        api: api,
        store: store,
        downloads: Directory('${root.path}/novel-downloads'),
        job: job,
        cancelled: () => cancelled,
        onWaiting: (message) {
          unawaited(update({'message': message}));
          unawaited(
            FlutterForegroundTask.updateService(
              notificationTitle: 'Téléchargement en attente',
              notificationText: message,
            ),
          );
        },
        onResumed: () {
          unawaited(update({'message': 'Téléchargement en cours'}));
          unawaited(
            FlutterForegroundTask.updateService(
              notificationTitle: 'Téléchargement du roman',
              notificationText:
                  '${job['done']} / ${job['total']} chapitres · ${job['title']}',
            ),
          );
        },
        progress: (done, total) {
          unawaited(update({'done': done, 'total': total}));
          if (job['message'] == 'Téléchargement en cours') {
            unawaited(
              FlutterForegroundTask.updateService(
                notificationTitle: 'Téléchargement du roman',
                notificationText: '$done / $total chapitres · ${job['title']}',
              ),
            );
          }
        },
      );
      await pending;
      await update({
        'state': 'ready',
        'message': 'Téléchargement terminé. Ouvrez Épinal pour finaliser.',
      });
      await _notify(
        'Roman prêt',
        '${job['title']} : ouvrez Épinal pour finaliser.',
      );
    } catch (e) {
      try {
        await pending;
        final message = cancelled
            ? 'Opération interrompue ; la reprise est possible.'
            : e is FormatException
            ? e.message
            : 'Téléchargement interrompu. Vérifiez votre connexion puis réessayez.';
        await update({
          'state': cancelled ? 'cancelled' : 'failed',
          'message': message,
        });
        if (!cancelled) await _notify('Téléchargement interrompu', message);
      } catch (_) {}
    } finally {
      api.close();
      await FlutterForegroundTask.stopService();
    }
  }

  Future<void> _notify(String title, String body) async {
    try {
      final plugin = FlutterLocalNotificationsPlugin();
      await plugin.initialize(
        settings: const InitializationSettings(
          android: AndroidInitializationSettings('@mipmap/ic_launcher'),
        ),
      );
      await plugin.show(
        id: 7302,
        title: title,
        body: body,
        notificationDetails: const NotificationDetails(
          android: AndroidNotificationDetails(
            'epinal_operations_complete',
            'Opérations terminées',
            channelDescription: 'Résultat des téléchargements',
            importance: Importance.defaultImportance,
            priority: Priority.defaultPriority,
          ),
        ),
      );
    } catch (_) {
      /* Permission refusée ou notifications indisponibles. */
    }
  }

  @override
  void onReceiveData(Object data) {
    if (data == 'cancel') cancelled = true;
  }

  @override
  void onRepeatEvent(DateTime timestamp) {}
  @override
  Future<void> onDestroy(DateTime timestamp, bool isTimeout) async {
    cancelled = true;
    if (!isTimeout) return;
    // Android 15 limits dataSync foreground time. Do not restart a timed-out
    // transfer indefinitely; keep its cache and tell the user to resume later.
    try {
      await pending;
      final root = await getApplicationDocumentsDirectory();
      final store = NovelJobStore(Directory('${root.path}/novel-operations'));
      final job = await store.read();
      if (job != null && {'queued', 'running'}.contains(job['state'])) {
        await store.write({
          ...job,
          'state': 'failed',
          'message':
              'Android a interrompu le service. Ouvrez Épinal pour reprendre.',
        });
      }
    } catch (_) {}
  }

  @override
  void onNotificationPressed() {
    FlutterForegroundTask.launchApp('/');
  }
}

void initNovelBackground() {
  FlutterForegroundTask.initCommunicationPort();
  FlutterForegroundTask.init(
    androidNotificationOptions: AndroidNotificationOptions(
      channelId: 'epinal_operations',
      channelName: 'Téléchargements en cours',
      channelDescription: 'Progression des romans',
      onlyAlertOnce: true,
    ),
    iosNotificationOptions: const IOSNotificationOptions(
      showNotification: false,
      playSound: false,
    ),
    foregroundTaskOptions: ForegroundTaskOptions(
      eventAction: ForegroundTaskEventAction.nothing(),
      allowWakeLock: true,
      allowWifiLock: true,
      allowAutoRestart: true,
      stopWithTask: false,
    ),
  );
}
