import 'package:epinal_reader/update.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test(
    'la mise à jour Android choisit l’APK et respecte la version installée',
    () {
      final release = <String, dynamic>{
        'tag_name': 'v1.0.21',
        'assets': [
          {
            'name': 'Epinal.apk',
            'browser_download_url':
                'https://github.com/elfred434/Epinal-reader-/releases/download/v1.0.21/Epinal.apk',
            'digest': 'sha256:${'a' * 64}',
          },
        ],
      };
      final update = Updater.parseRelease(release, installedBuild: 19)!;
      expect(update.asset.path, endsWith('Epinal.apk'));
      expect(update.digest, 'a' * 64);
      expect(Updater.parseRelease(release, installedBuild: 21), isNull);
      expect(
        () => Updater.parseRelease({'tag_name': 'bad'}, installedBuild: 0),
        throwsException,
      );
    },
  );
  test('le canal test ignore les versions stables et vérifie son APK', () {
    Map<String, dynamic> release(int n) => {
      'tag_name': 'epinal-test-v$n',
      'draft': false,
      'prerelease': true,
      'assets': [
        {
          'name': 'Epinal-Romans-Test.apk',
          'browser_download_url':
              'https://github.com/elfred434/Epinal-reader-/releases/download/epinal-test-v$n/Epinal-Romans-Test.apk',
          'digest': 'sha256:${'b' * 64}',
        },
      ],
    };
    final stable = {
      'tag_name': 'v1.0.999',
      'draft': false,
      'prerelease': false,
      'assets': [],
    };
    expect(
      Updater.parsePreviewReleases([
        stable,
        release(2),
        release(10),
      ], installedBuild: 1)!.build,
      10,
    );
    expect(
      Updater.parsePreviewReleases([stable, release(2)], installedBuild: 2),
      isNull,
    );
    final bad = release(3);
    (bad['assets'] as List).first['browser_download_url'] =
        'https://github.com/elfred434/Epinal-reader-/releases/download/v1.0.99/Epinal-Romans-Test.apk';
    expect(
      () => Updater.parsePreviewReleases([bad], installedBuild: 2),
      throwsException,
    );
  });
}
