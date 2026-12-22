# Référence — carte de graine façon Chunkbase : analyse visuelle et technique

Source : https://www.chunkbase.com/apps/seed-map

Cette fiche sert de référence de conception pour la carte de graine de MineSide.
Les détails d'implémentation non vérifiés sont signalés comme tels ; les schémas
sont conceptuels et non des captures d'écran. La disponibilité des options dépend
de la version de Minecraft et seules les fonctions listées dans la feuille de
route sont implémentées dans MineSide.

## 1. Caractéristiques visuelles

### Organisation générale

-   En-tête de navigation Chunkbase : accueil, applications, mods et
    tutoriels.
-   Titre Seed Map, formulaire de configuration au-dessus de la carte,
    paramètres complémentaires en dessous.
-   Grande carte interactive centrale avec commandes intégrées,
    documentation et détails contextuels.
-   Champs de seed, version, dimension, structures, biomes et couleurs.

### Apparence de la carte

-   Vue cartographique de dessus, zones colorées par biome et frontières
    entre biomes.
-   Ombrage du relief, icônes de structures, grille de coordonnées
    facultative.
-   Marqueurs personnalisés, polygones colorés, lignes de mesure et
    indications de position.
-   Fenêtres contextuelles lors de la sélection d'une structure.
-   Palettes Classic et In-game ; les codes HEX exacts ne sont pas
    confirmés.

### Couches et modes

  Mode        Fonction
  ----------- ------------------------------------------------
  Biomes      Répartition des biomes à une hauteur réglable
  Elevation   Variations d'altitude du terrain
  Climate     Paramètres climatiques de génération
  Caves       Grottes de l'Overworld à une hauteur Y choisie
  Caverns     Cavités du Nether à une altitude choisie

Les modes disponibles dépendent de la dimension et de la version.

## 2. Fonctionnalités interactives

### Configuration du monde

-   Saisie de seed, génération aléatoire, seeds récentes et
    enregistrées.
-   Importation d'une seed depuis une sauvegarde.
-   Sélection de la version, de l'édition et de la dimension (Overworld,
    Nether, End).
-   Activation des structures, mise en évidence des biomes, hauteur des
    biomes.
-   Palette de couleurs, ombrage du terrain, coordonnées X/Z, grille et
    paramètres.

### Navigation

-   Déplacement par glissement, zoom à la molette, sélection d'une icône
    pour afficher ses détails.
-   Navigation vers des coordonnées précises, marqueurs et plein écran.
-   Prise en charge des interactions tactiles selon le navigateur.
-   Les raccourcis clavier précis et gestes avancés doivent être
    vérifiés dans la documentation du site avant de les reproduire.

### Recherche avancée

Recherche de structures et de biomes, combinaisons de structures
proches, conditions de terrain et recherches prédéfinies (presets).
Exemple conceptuel : rechercher un village proche d'une rivière, dans
des plaines et sur un terrain relativement plat.

### Marqueurs et zones

-   Marqueurs avec coordonnées X/Z, nom, couleur et persistance ;
    modification, suppression et masquage.
-   Dessin de polygones, nom et couleur, déplacement des sommets et
    points intermédiaires, sauvegarde et suppression.
-   Alignement des sommets sur les blocs et accrochage aux contours
    d'autres zones.

### Mesure et exploration

-   Mesure en ligne droite ou distance de Manhattan suivant les axes X
    et Z.
-   Trajets composés de plusieurs segments, affichage des distances
    individuelles et du total.
-   Marquage de structures comme terminées ou visitées, avec icônes
    atténuées.

### Partage et exportation

-   Liens vers une position et une configuration de carte.
-   Partage de captures d'écran.
-   Export et import des données enregistrées : marqueurs, zones et
    lieux terminés.

## 3. Caractéristiques techniques

### Architecture fonctionnelle

1.  Le navigateur gère l'interface et les interactions.
2.  La configuration fournit la seed, la version, l'édition et la
    dimension.
3.  Un moteur de génération calcule les biomes, le relief et les
    structures.
4.  Le moteur cartographique affiche les données visibles selon la
    position, le zoom et les couches actives.
5.  Le stockage local conserve les préférences et données d'exploration.

Ce schéma est une déduction fonctionnelle, pas une architecture
officielle publiée.

### Technologies

  -----------------------------------------------------------------------
  Technologie                         Statut
  ----------------------------------- -----------------------------------
  HTML, CSS, JavaScript               Présents ou utilisés pour
                                      l'interface et certains algorithmes

  Stockage local du navigateur        Documenté

  Génération procédurale              Fonctionnalité centrale

  Importation de sauvegardes          Documentée

  Canvas 2D, WebGL, WebAssembly       Non vérifiés

  React, TypeScript, Web Workers      Non vérifiés

  Bibliothèque cartographique         Non identifiés
  externe, framework backend          
  -----------------------------------------------------------------------

### Génération procédurale

Une seed associée à une version et aux mêmes paramètres de génération
permet de prédire de manière déterministe des caractéristiques du monde,
sous réserve des limites du site. Les données d'entrée initialisent les
générateurs, qui calculent biomes, relief et structures ; le rendu
sélectionne ensuite les données visibles.

### Projets et contributions mentionnés

-   Amidst : références pour les couleurs des biomes
    (https://github.com/toolbox4minecraft/amidst).
-   Bedrockified : prise en charge de Bedrock Edition
    (https://github.com/Earthcomputer/bedrockified).
-   Algorithmes de slime chunks et portages JavaScript.

### Zoom et performances

Certaines structures sont masquées lorsque le zoom est éloigné pour
préserver la lisibilité. Le niveau de détail varie avec l'échelle. Les
stratégies exactes de cache, de rendu et de répartition des calculs ne
sont pas confirmées.

### Données et stockage

  Donnée                           Conservation
  -------------------------------- -----------------------
  Seeds récentes et enregistrées   Locale
  Marqueurs et zones               Locale
  Structures terminées             Locale
  Mesures temporaires              Non enregistrées
  Données exportées                Fichier de sauvegarde

La suppression des données du navigateur peut entraîner la perte des
éléments enregistrés. L'exportation permet de transférer les données
vers un autre navigateur.

### Compatibilité

Navigateurs récents : Chrome, Firefox, Edge et Safari. Interface
utilisable à la souris, au clavier et sur écran tactile ; certaines
fonctions peuvent être désactivées sur les anciens navigateurs.

### Limites

-   Certaines structures prévues peuvent être absentes dans le monde
    réel.
-   Les positions des donjons et des points d'apparition peuvent manquer
    de précision.
-   Certaines structures souterraines n'ont pas de coordonnée Y
    affichée.
-   Les côtes peuvent différer du terrain réel, les biomes ne
    correspondant pas toujours exactement à la surface.
-   Les mods et packs de données peuvent modifier la génération.
-   Pour un monde généré avec plusieurs versions, sélectionner la
    version ayant généré chaque région.
-   La précision de certaines prédictions Bedrock peut diminuer très
    loin de l'origine.

## 4. Reproduction d'une application similaire

  Module                          Complexité estimée
  ------------------------------- --------------------
  Interface et paramètres         Faible
  Navigation et zoom              Moyenne
  Marqueurs                       Faible
  Dessin de polygones             Moyenne
  Mesure des distances            Faible
  Sauvegarde locale               Faible
  Importation et exportation      Moyenne
  Rendu des biomes                Élevée
  Génération du relief            Élevée
  Localisation des structures     Très élevée
  Compatibilité multiversion      Très élevée
  Compatibilité Java et Bedrock   Très élevée
  Recherche avancée               Très élevée
  Optimisation des performances   Élevée

Le principal défi est la reproduction fidèle et performante des
algorithmes de génération de Minecraft. Séparer le moteur de génération,
le rendu cartographique, les outils d'interaction et le stockage
facilite leur évolution indépendante.
