RingtoneTransfer — prototype Android (compilation dans le cloud)

IMPORTANT
Ce projet est un prototype non encore validé sur Samsung A54 Android 14 et Huawei P8 Android 6. Ne pas restaurer les 186 contacts d'un coup. Il faudra d'abord contrôler l'export et faire un essai sur un contact de test.

COMPILATION SANS INSTALLER ANDROID STUDIO OU JAVA SUR LE PC
La compilation est prévue par GitHub Actions, dans les serveurs de GitHub. Le PC Windows 32 bits sert uniquement à téléverser les fichiers et télécharger l'APK.

1. Créer/se connecter à un compte sur https://github.com
2. Créer un nouveau dépôt (New repository). Nom : RingtoneTransfer. Choisir Private si souhaité. Valider Create repository.
3. Dans le dépôt, choisir Add file > Upload files.
4. Décompresser cette archive sur le PC. Afficher aussi les fichiers cachés pour voir le dossier .github. Téléverser TOUT le contenu du dossier décompressé, y compris .github, app, les fichiers Gradle et README.txt. Ne téléverser pas le dossier parent RingtoneTransfer lui-même : téléverser son contenu.
5. Valider avec Commit changes sur la branche main.
6. Ouvrir l'onglet Actions. Le workflow Build Android APK doit démarrer automatiquement. Cliquer sur son exécution.
7. Attendre la coche verte. En bas de la page, rubrique Artifacts, télécharger RingtoneTransfer-debug-apk. Décompresser le ZIP téléchargé : il contient app-debug.apk.

Si GitHub affiche une erreur rouge, ne pas recommencer au hasard : copier ici le message d'erreur ou joindre une capture d'écran.

UTILISATION PRÉVUE
- Installer le même APK sur le Samsung et sur le Huawei.
- Sur le Samsung, exporter le JSON des sonneries personnalisées.
- Examiner le nombre d'entrées exportées et le fichier avant toute restauration.
- Sur le Huawei, importer seulement après vérification, d'abord avec un contact test.

LIMITES DU CODE ACTUEL
- Les fichiers audio doivent exister sur les deux appareils avec exactement le même nom.
- Les entrées où le nom audio ne peut pas être retrouvé sont ignorées.
- Les numéros sont normalisés simplement ; les formats nationaux/internationaux peuvent nécessiter une harmonisation.
- Les correspondances ambiguës sont ignorées.
- L'application ne fusionne ni ne supprime les contacts, mais une restauration complète n'est pas sans risque tant que le test sur un contact n'a pas été validé.
