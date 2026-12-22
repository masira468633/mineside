# Politique de sécurité

MineSide est un projet local : le PC écoute sur le réseau local et le téléphone s'y connecte en TLS 1.3. La sécurité de cette liaison fait partie des priorités du projet.

## Signaler une vulnérabilité

Merci de **ne pas ouvrir d'issue publique** pour un problème de sécurité.

Utilise le formulaire privé GitHub :
https://github.com/masira468633/mineside/security/advisories/new

Merci d'inclure si possible :

- une description du problème et de son impact ;
- les étapes de reproduction ou une preuve de concept ;
- la version du mod et de l'application concernée.

## Périmètre

Sont notamment concernés :

- l'appairage, l'épinglage du certificat et le stockage des jetons d'appareil ;
- le serveur local du mod (port `27431`, TLS, limites de trames) ;
- les commandes `/mineside` et le chat distant (`SEND_CHAT`) ;
- l'application Android (stockage local, import/export de waypoints).

Les failles propres à Minecraft, Fabric, Android ou aux bibliothèques tierces doivent être signalées à leurs mainteneurs respectifs.

## Bonnes pratiques

- Ne partage jamais `config/mineside/identity.key`, `devices.json` ni `android/keystore.properties`.
- Révoque un appareil perdu avec `/mineside revoke <id>`.
- Limite l'exposition réseau : utilise de préférence un Wi-Fi de confiance ou la connexion USB.
