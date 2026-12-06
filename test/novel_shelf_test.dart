import 'package:epinal_reader/main.dart';
import 'package:epinal_reader/storage.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:package_info_plus/package_info_plus.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('un écran dédié ne montre que les livres liés à Novel Readers', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1000, 1200);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    SharedPreferences.setMockInitialValues({
      'novelreader.book.mon-roman': 'online',
      'novelreader.book.autre-lien': 'online',
      'novelreader.book.supprime': 'missing',
      'library.lastOpened': 'normal',
    });
    PackageInfo.setMockInitialValues(
      appName: 'Épinal',
      packageName: 'com.epinal.reader',
      version: '1.0.28',
      buildNumber: '28',
      buildSignature: '',
    );
    final library = Library()..prefs = await SharedPreferences.getInstance();
    final online = Book(
      id: 'online',
      title: 'Le roman en ligne',
      author: 'Auteur',
    );
    final normal = Book(
      id: 'normal',
      title: 'Livre classique',
      author: 'Auteur',
    );
    library.books = [online, normal];
    await tester.pumpWidget(Epinal(library: library));
    await tester.pumpAndSettle();
    expect(find.text('Le roman en ligne'), findsOneWidget);
    expect(find.text('Livre classique'), findsWidgets);
    await tester.tap(find.text('Romans importés'));
    await tester.pumpAndSettle();
    expect(find.text('Le roman en ligne'), findsOneWidget);
    expect(find.text('Livre classique'), findsNothing);
    expect(find.text('1 livre'), findsOneWidget);
    expect(find.text('Reprendre la lecture'), findsNothing);
    expect(find.byTooltip('Options du livre'), findsOneWidget);
    await tester.tap(find.byTooltip('Vue cartes'));
    await tester.pumpAndSettle();
    expect(find.byType(SliverGrid), findsOneWidget);
    expect(find.text('Livre classique'), findsNothing);
    await tester.tap(find.byTooltip('Retour à la bibliothèque'));
    await tester.pumpAndSettle();
    expect(find.text('Votre bibliothèque'), findsOneWidget);
    expect(library.books, [online, normal]);
  });
  testWidgets(
    'état vide si aucun roman importé, même avec des EPUB classiques',
    (tester) async {
      tester.view.physicalSize = const Size(1000, 1200);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      SharedPreferences.setMockInitialValues({
        'novelreader.book.supprime': 'id-absent',
      });
      final library = Library()..prefs = await SharedPreferences.getInstance();
      library.books = [
        Book(id: 'normal', title: 'Livre classique', author: 'Auteur'),
      ];
      await tester.pumpWidget(
        MaterialApp(
          home: Shelf(
            library: library,
            appearance: 'light',
            onAppearance: (_) {},
            novelOnly: true,
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('Aucun roman importé'), findsOneWidget);
      expect(find.text('Livre classique'), findsNothing);
      expect(library.books, hasLength(1));
    },
  );
  testWidgets('un roman ajouté sans téléchargement est clairement identifié', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1000, 1200);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    SharedPreferences.setMockInitialValues({});
    final library = Library()..prefs = await SharedPreferences.getInstance();
    final pending = Book(
      id: 'online-pending',
      title: 'Roman en attente',
      author: 'Auteur',
      onlineSlug: 'roman',
      onlinePending: true,
    );
    library.books = [pending];
    await tester.pumpWidget(
      MaterialApp(
        home: Shelf(
          library: library,
          appearance: 'light',
          onAppearance: (_) {},
          novelOnly: true,
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.text('Roman en attente'), findsOneWidget);
    expect(find.text('CHAPITRES NON TÉLÉCHARGÉS'), findsOneWidget);
    await tester.tap(find.byTooltip('Options du livre'));
    await tester.pumpAndSettle();
    expect(find.text('Télécharger les chapitres'), findsOneWidget);
    expect(find.text('Exporter le livre EPUB'), findsNothing);
  });
}
