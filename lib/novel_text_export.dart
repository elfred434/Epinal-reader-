import 'dart:convert';
import 'dart:typed_data';
import 'package:archive/archive.dart';
import 'package:html/parser.dart' as html;

/// Export the edition already installed in Épinal; never fetch or overwrite it.
Uint8List novelEpubToText(Uint8List bytes) {
  if (bytes.isEmpty || bytes.length > 50 * 1024 * 1024)
    throw const FormatException('Livre trop volumineux.');
  final archive = ZipDecoder().decodeBytes(bytes, verify: true);
  if (archive.files.length > 5000 ||
      archive.files.fold<int>(0, (n, f) => n + f.size) > 80 * 1024 * 1024)
    throw const FormatException('Livre trop volumineux.');
  final chapters = <(num, ArchiveFile)>[];
  for (final f in archive.files) {
    final m = RegExp(
      r'^OEBPS/chapter-(\d+(?:\.\d+)?)\.xhtml$',
    ).firstMatch(f.name);
    if (m != null) chapters.add((num.parse(m.group(1)!), f));
  }
  chapters.sort((a, b) => a.$1.compareTo(b.$1));
  if (chapters.isEmpty ||
      chapters.map((c) => c.$1).toSet().length != chapters.length)
    throw const FormatException('Chapitres du roman introuvables.');
  final output = StringBuffer();
  for (final chapter in chapters) {
    final data = chapter.$2.content as List<int>;
    final doc = html.parse(utf8.decode(data));
    for (final element in doc.querySelectorAll('body h1, body p')) {
      final text = element.text.trim();
      if (text.isNotEmpty) output.writeln('$text\n');
    }
  }
  final result = utf8.encode(output.toString());
  if (result.isEmpty || result.length > 80 * 1024 * 1024)
    throw const FormatException('Texte vide ou trop volumineux.');
  return Uint8List.fromList(result);
}

/// Read a single chapter from the installed internal EPUB while offline.
List<String>? readLocalNovelChapter((Uint8List, num) args) {
  final bytes = args.$1, number = args.$2;
  if (bytes.isEmpty ||
      bytes.length > 50 * 1024 * 1024 ||
      !number.isFinite ||
      !RegExp(r'^\d+(?:\.\d+)?$').hasMatch('$number'))
    return null;
  final archive = ZipDecoder().decodeBytes(bytes, verify: true);
  if (archive.files.length > 5000 ||
      archive.files.fold<int>(0, (n, f) => n + f.size) > 80 * 1024 * 1024)
    return null;
  final file = archive.findFile('OEBPS/chapter-$number.xhtml');
  if (file == null) return null;
  final doc = html.parse(utf8.decode(file.content as List<int>));
  final texts = doc
      .querySelectorAll('body p')
      .map((p) => p.innerHtml)
      .where((s) => s.trim().isNotEmpty)
      .toList();
  return texts.isEmpty ? null : texts;
}
