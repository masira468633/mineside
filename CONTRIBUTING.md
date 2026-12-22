# Contribuer à MineSide

Merci de l'intérêt porté au projet ! Les contributions (correctifs, documentation, traductions, retours de test) sont bienvenues.

## Avant de commencer

- Pour un **bug** ou une **idée**, ouvre une issue en utilisant les modèles proposés.
- Pour une **vulnérabilité**, ne crée pas d'issue publique : suis [`SECURITY.md`](SECURITY.md).
- Pour un **changement de code**, ouvre d'abord une issue ou une discussion pour aligner l'approche, puis une pull request.

## Mettre en place l'environnement

Prérequis détaillés dans le [README](README.md#prérequis).

```powershell
# Mod PC (JDK 25)
.\pc-mod\gradlew.bat -p pc-mod test build

# Android (JDK 21 + ANDROID_HOME)
powershell -ExecutionPolicy Bypass -File tools\build-android.ps1
```

Les scripts `tools/build-mod.ps1` et `tools/build-android.ps1` acceptent `-Jdk25`, `-Jdk21` et `-AndroidHome` pour pointer vers tes installations.

## Conventions

- **Code** : style existant, pas de reformatage massif des fichiers non concernés.
- **Protocole** : toute évolution reste rétrocompatible (champs ajoutés en fin de payload, messages inconnus ignorés) et met à jour les vecteurs golden Java **et** Kotlin.
- **Assets Minecraft** : ne pas ajouter d'assets extraits du jeu sans passer par `tools/extract-mc-assets.ps1` ; ils ne sont pas couverts par la licence MIT.
- **Secrets** : ne jamais committer `identity.*`, `devices.json`, `keystore.properties`, `*.keystore` ni `local.properties`.
- **Documentation** : si tu modifies le protocole, l'architecture ou les commandes, mets à jour `docs/` et le README.

## Pull request

1. Pars de `main` et garde des commits clairs et ciblés.
2. Vérifie que les tests du mod et de l'application passent (voir la [CI](.github/workflows/ci.yml)).
3. Remplis le modèle de pull request et décris ce qui a été testé (unitaire, build, matériel réel).
