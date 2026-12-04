import 'dart:convert';
import 'dart:io';
import 'package:crypto/crypto.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;
import 'package:package_info_plus/package_info_plus.dart';
import 'package:path_provider/path_provider.dart';

class AppUpdate {
  final int build;
  final String version;
  final Uri asset;
  final String digest;
  AppUpdate(this.build, this.version, this.asset, this.digest);
}

class Updater {
  static const api =
      'https://api.github.com/repos/elfred434/Epinal-reader-/releases/latest';
  static const preview = bool.fromEnvironment('EPINAL_PREVIEW');
  static const previewApi =
      'https://api.github.com/repos/elfred434/Epinal-reader-/releases?per_page=100';
  static const native = MethodChannel('com.epinal.reader/native');
  static Future<AppUpdate?> check() async {
    final r = await http
        .get(
          Uri.parse(preview ? previewApi : api),
          headers: {'Accept': 'application/vnd.github+json'},
        )
        .timeout(const Duration(seconds: 20));
    if (r.statusCode == 404) return null;
    if (r.statusCode != 200)
      throw Exception('GitHub indisponible (${r.statusCode}).');
    final info = await PackageInfo.fromPlatform();
    final data = jsonDecode(r.body);
    final installed = int.tryParse(info.buildNumber) ?? 0;
    if (preview)
      return parsePreviewReleases(data as List, installedBuild: installed);
    return parseRelease(
      data as Map<String, dynamic>,
      installedBuild: installed,
    );
  }

  static AppUpdate? parsePreviewReleases(
    List<dynamic> releases, {
    required int installedBuild,
  }) {
    final candidates = releases
        .whereType<Map<String, dynamic>>()
        .where(
          (r) =>
              r['draft'] == false &&
              r['prerelease'] == true &&
              RegExp(
                r'^epinal-test-v[1-9][0-9]*$',
              ).hasMatch(r['tag_name'] as String? ?? ''),
        )
        .toList();
    candidates.sort(
      (a, b) => int.parse(
        (b['tag_name'] as String).substring(13),
      ).compareTo(int.parse((a['tag_name'] as String).substring(13))),
    );
    if (candidates.isEmpty) return null;
    return parseRelease(
      candidates.first,
      installedBuild: installedBuild,
      previewChannel: true,
    );
  }

  static AppUpdate? parseRelease(
    Map<String, dynamic> j, {
    required int installedBuild,
    bool previewChannel = false,
  }) {
    final version = j['tag_name'] as String? ?? '';
    final match =
        (previewChannel
                ? RegExp(r'^epinal-test-v([1-9][0-9]*)$')
                : RegExp(r'^v1\.0\.(\d+)$'))
            .firstMatch(version);
    if (match == null) throw Exception('Version GitHub non reconnue.');
    final build = int.parse(match.group(1)!);
    if (build <= installedBuild) return null;
    final assets = j['assets'] as List;
    final fileName = previewChannel ? 'Epinal-Romans-Test.apk' : 'Epinal.apk';
    final asset = assets.where((a) => a['name'] == fileName).firstOrNull;
    if (asset == null) throw Exception('APK absent de la version publiée.');
    final url = Uri.parse(asset['browser_download_url'] as String);
    if (url.scheme != 'https' ||
        url.host != 'github.com' ||
        url.path !=
            '/elfred434/Epinal-reader-/releases/download/$version/$fileName') {
      throw Exception('Adresse de téléchargement incorrecte.');
    }
    final digest = asset['digest'] as String? ?? '';
    if (!RegExp(r'^sha256:[a-f0-9]{64}$').hasMatch(digest)) {
      throw Exception('Empreinte SHA-256 absente ou invalide.');
    }
    return AppUpdate(build, version, url, digest.substring(7));
  }

  static Future<void> download(AppUpdate update) async {
    final directory = Directory(
      '${(await getTemporaryDirectory()).path}/updates',
    );
    await directory.create(recursive: true);
    final part = File('${directory.path}/Epinal.part');
    final dest = File('${directory.path}/Epinal.apk');
    final client = http.Client();
    IOSink? sink;
    try {
      final response = await client
          .send(http.Request('GET', update.asset))
          .timeout(const Duration(seconds: 30));
      if (response.statusCode != 200)
        throw Exception('Téléchargement impossible (${response.statusCode}).');
      sink = part.openWrite();
      int size = 0;
      await for (final chunk in response.stream.timeout(
        const Duration(seconds: 45),
      )) {
        size += chunk.length;
        if (size > 200 * 1024 * 1024) throw Exception('APK trop volumineux.');
        sink.add(chunk);
      }
      await sink.flush();
      await sink.close();
      sink = null;
      final hash = (await sha256.bind(part.openRead()).first).toString();
      if (hash != update.digest)
        throw Exception('L’empreinte de l’APK ne correspond pas.');
      if (await dest.exists()) await dest.delete();
      await part.rename(dest.path);
    } finally {
      await sink?.close();
      client.close();
      if (await part.exists()) await part.delete();
    }
  }

  static Future<String?> install() =>
      native.invokeMethod<String>('installUpdate');
}
