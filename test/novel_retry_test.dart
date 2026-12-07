import 'dart:async';
import 'dart:io';
import 'package:epinal_reader/novel_online.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const jsonHeader = {'content-type': 'application/json'};
  const list =
      '[{"chapterNumber":1,"title":"Un"},{"chapterNumber":2,"title":"Deux"}]';
  const chapter = '{"paragraphs":[{"content":"Texte"}]}';
  test(
    'la liste et les chapitres reprennent après des coupures temporaires',
    () async {
      final root = await Directory.systemTemp.createTemp('epinal-retry-');
      var listCalls = 0, contentCalls = 0, waits = 0, resumes = 0;
      final client = MockClient((request) async {
        if (request.url.path.endsWith('/chapters')) {
          listCalls++;
          if (listCalls == 1) return http.Response('indisponible', 503);
          return http.Response(list, 200, headers: jsonHeader);
        }
        contentCalls++;
        if (contentCalls == 1) throw const SocketException('Réseau interrompu');
        return http.Response(chapter, 200, headers: jsonHeader);
      });
      final api = NovelApi(client: client);
      try {
        final (items, contents) =
            await OnlineNovelDownloader(
              api,
              OnlineDownloadCache(root),
              maxParallel: 2,
              retryBase: const Duration(milliseconds: 1),
              retryMax: const Duration(milliseconds: 5),
            ).collect(
              'roman',
              refresh: false,
              cancelled: () => false,
              onWaiting: (_) => waits++,
              onResumed: () => resumes++,
            );
        expect(items.length, 2);
        expect(contents.length, 2);
        expect(listCalls, 3);
        expect(contentCalls, 3);
        expect(waits, 2);
        expect(resumes, 2);
      } finally {
        client.close();
        await root.delete(recursive: true);
      }
    },
  );
  test(
    'le délai Retry-After est respecté avant une nouvelle requête',
    () async {
      final root = await Directory.systemTemp.createTemp('epinal-retry-after-');
      var listCalls = 0;
      final client = MockClient((request) async {
        if (request.url.path.endsWith('/chapters')) {
          listCalls++;
          if (listCalls == 1)
            return http.Response('', 429, headers: {'retry-after': '1'});
          return http.Response(
            '[{"chapterNumber":1,"title":"Un"}]',
            200,
            headers: jsonHeader,
          );
        }
        return http.Response(chapter, 200, headers: jsonHeader);
      });
      final watch = Stopwatch()..start();
      try {
        await OnlineNovelDownloader(
          NovelApi(client: client),
          OnlineDownloadCache(root),
          retryBase: Duration.zero,
        ).collect('roman', refresh: false, cancelled: () => false);
        expect(watch.elapsedMilliseconds, greaterThanOrEqualTo(950));
        expect(listCalls, 3);
      } finally {
        client.close();
        await root.delete(recursive: true);
      }
    },
  );
  test(
    'une interruption annule rapidement une attente de reconnexion',
    () async {
      final root = await Directory.systemTemp.createTemp(
        'epinal-retry-cancel-',
      );
      var cancel = false;
      final waiting = Completer<void>();
      final client = MockClient((_) async => http.Response('', 503));
      try {
        final future =
            OnlineNovelDownloader(
              NovelApi(client: client),
              OnlineDownloadCache(root),
              retryBase: const Duration(seconds: 30),
            ).collect(
              'roman',
              refresh: false,
              cancelled: () => cancel,
              onWaiting: (_) {
                if (!waiting.isCompleted) waiting.complete();
              },
            );
        final result = expectLater(future, throwsFormatException);
        await waiting.future.timeout(const Duration(seconds: 2));
        final watch = Stopwatch()..start();
        cancel = true;
        await result.timeout(const Duration(seconds: 2));
        expect(watch.elapsedMilliseconds, lessThan(1000));
      } finally {
        client.close();
        await root.delete(recursive: true);
      }
    },
  );
  test('une réponse permanente est signalée sans relance', () async {
    final root = await Directory.systemTemp.createTemp('epinal-no-retry-');
    var calls = 0;
    final client = MockClient((_) async {
      calls++;
      return http.Response('', 404);
    });
    try {
      await expectLater(
        OnlineNovelDownloader(
          NovelApi(client: client),
          OnlineDownloadCache(root),
        ).collect('roman', refresh: false, cancelled: () => false),
        throwsFormatException,
      );
      expect(calls, 1);
    } finally {
      client.close();
      await root.delete(recursive: true);
    }
  });
  test(
    'une erreur définitive arrête rapidement les autres travailleurs en attente',
    () async {
      final root = await Directory.systemTemp.createTemp('epinal-retry-fatal-');
      final waiting = Completer<void>();
      final bothStarted = Completer<void>();
      var started = 0;
      final client = MockClient((request) async {
        if (request.url.path.endsWith('/chapters'))
          return http.Response(list, 200, headers: jsonHeader);
        started++;
        if (started == 2) bothStarted.complete();
        await bothStarted.future;
        if (request.url.path.endsWith('chapter-1'))
          return http.Response('', 503);
        await waiting.future;
        return http.Response('', 404);
      });
      try {
        final watch = Stopwatch()..start();
        await expectLater(
          OnlineNovelDownloader(
            NovelApi(client: client),
            OnlineDownloadCache(root),
            maxParallel: 2,
            retryBase: const Duration(seconds: 30),
          ).collect(
            'roman',
            refresh: false,
            cancelled: () => false,
            onWaiting: (_) {
              if (!waiting.isCompleted) waiting.complete();
            },
          ),
          throwsFormatException,
        ).timeout(const Duration(seconds: 3));
        expect(watch.elapsedMilliseconds, lessThan(2000));
      } finally {
        client.close();
        await root.delete(recursive: true);
      }
    },
  );
}
