# AblejossLink

**Convertisseur de projets Ableton Live → [JossLink](https://github.com/Jean-Christophe79/JossLink)**, la boîte à rythme / séquenceur MIDI pour Android.

AblejossLink tourne sur le Mac. Il lit un dossier de projets Ableton (une setlist : un projet par morceau) et fabrique un petit dossier à copier sur le téléphone ou la tablette : plus besoin d'y transférer les projets Ableton, souvent volumineux.

*English below.*

## Ce qu'il fait

- **Avec un arrangement** : la piste **DRUM** (la boîte à rythme) devient un morceau JossLink — l'arrangement est découpé en séquences enchaînées comme dans Ableton. La piste **AUDIO TRACK** (le son joué en parallèle) est découpée à la bonne longueur, convertie en FLAC et placée au bon endroit.
- **Sans arrangement** (clips de Session seulement) : chaque clip devient une séquence, en **mode session**. Les **follow actions** d'Ableton deviennent des enchaînements JossLink : « jouée 2 fois puis la suivante », « 1 fois puis Stop »… (Suivant, Précédent, Premier, Dernier, Saut et Stop sont repris).
- **Vérifie la structure** de chaque projet (✓ / ⚠ / ✗) et laisse choisir la piste de la boîte à rythme, la piste audio et le découpage.
- **Affectation des notes** : chaque note jouée dans Ableton (avec le nom de son pad dans le Drum Rack) est attribuée à un instrument JossLink. Proposée automatiquement, modifiable, mémorisée pour les morceaux suivants.
- Crée la **setlist** JossLink dans l'ordre des projets.
- **Envoie le tout par câble USB** vers le téléphone ou la tablette, en un clic.

Les projets Ableton sont seulement lus, jamais modifiés.

## Utilisation

1. Télécharge `AblejossLink.zip` dans les [Releases](https://github.com/Jean-Christophe79/AblejossLink/releases), décompresse, range `AblejossLink.app` dans Applications.
2. Premier lancement : **clic droit → Ouvrir** (l'appli n'est pas signée par Apple), puis confirmer.

   **Windows** : télécharge `AblejossLink-Windows.zip`, décompresse-le (clic droit → Extraire tout), puis lance `AblejossLink.exe` dans le dossier. Au premier lancement, si Windows affiche « Windows a protégé votre ordinateur » : **Informations complémentaires → Exécuter quand même** (l'appli n'est pas signée). Pour l'envoi USB : `winget install Google.PlatformTools` dans PowerShell ; pour les MP3 des pistes audio : `winget install Gyan.FFmpeg`.
   **Linux** : télécharge `AblejossLink-Linux.tar.gz`, puis `tar xzf AblejossLink-Linux.tar.gz` et lance `AblejossLink/bin/AblejossLink`. Pour l'envoi USB : `sudo apt install adb` ; pour les MP3 : `sudo apt install ffmpeg`.
   Java est inclus dans les trois versions. Sous Windows et Linux, les sons sont créés en WAV (FLAC sur Mac).
3. **Choisir le dossier…** : le dossier de la setlist (un projet Ableton par sous-dossier).
4. Vérifie chaque projet, les pistes et les instruments.
5. **Créer le dossier pour JossLink…** : un dossier « *setlist* - pour JossLink » est créé à côté, avec `Morceaux`, `Sons` et `Setlists`.
6. **Envoyer vers l'appareil (USB)…** : branche le téléphone ou la tablette, et AblejossLink compare avec ce qui est déjà sur l'appareil : les **nouveaux morceaux** sont envoyés et ajoutés à la setlist de l'appareil (à leur place dans l'ordre), les morceaux **déjà présents restent tels quels** (tu as pu les retoucher dans JossLink) sauf ceux que tu coches pour les remplacer, et une setlist déjà présente n'est jamais écrasée. Rien n'est effacé. Il faut le « débogage USB » activé sur l'appareil (Paramètres → À propos → Informations sur le logiciel → toucher 7 fois « Numéro de version », puis Options de développement → Débogage USB) et l'outil `adb` sur le Mac (fourni avec Android Studio, ou `brew install android-platform-tools`).
   Sans câble ni `adb` : copie le contenu de `Morceaux`, `Sons` et `Setlists` dans `Documents/JossLink` de l'appareil (Android File Transfer, OpenMTP…).
7. Dans JossLink : **Load → Setlists**.

**Ajouter un morceau à une setlist déjà convertie** : mets le nouveau projet Ableton dans le dossier de la setlist et rouvre-le dans AblejossLink. Il repère le morceau qui n'est pas encore dans le dossier pour JossLink et propose de le traiter seul : ses instruments sont calés sur ceux des autres morceaux (qui ne changent pas), seul ce morceau est créé, et à l'envoi seul lui part vers l'appareil, ajouté à la setlist.

**Un seul morceau** (nouveau ou retouché) : choisis-le dans la liste puis **« Ce morceau seul : créer et envoyer… »**. Seul ce morceau est recréé et envoyé (remplacé sur l'appareil après confirmation s'il y est déjà), et ajouté à la setlist de l'appareil s'il n'y est pas ; rien d'autre n'est touché.

**Une ligne = un son (appareil)…** : pour le live, chaque son de la setlist prend **la même ligne dans tous les morceaux**, et la table de mixage de JossLink (un niveau par ligne) se règle une fois pour toute la setlist. AblejossLink lit les morceaux **sur l'appareil** (avec tes retouches), reconnaît chaque son par son contenu (le même sample copié dans plusieurs morceaux est un seul son), montre le kit standard proposé puis, après confirmation, déplace les lignes et renvoie les morceaux. Une **sauvegarde** des morceaux de l'appareil est faite avant, dans `Sauvegardes appareil/<date>` du dossier pour JossLink. Le kit est gardé (`kit-setlist.json`) : les morceaux créés ensuite s'y rangent automatiquement.

**Importer un DrumSet…** : une batterie complète dans un seul fichier `.zip`, un son par pad, pour toute la setlist. Le nom de chaque fichier donne le pad et le nom affiché : `PAD1_Grosse_caisse.wav`, `PAD2_Snare.mp3`… jusqu'à `PAD32` (WAV, AIFF, MP3, FLAC). AblejossLink liste les instruments joués dans la setlist et propose un pad pour chacun (d'après son nom, modifiable, avec écoute avant / après) ; un instrument sans pad garde son son. Tu coches les morceaux à changer. Les rythmes, les vélocités et l'arrangement ne changent pas ; les versions d'avant sont dans `Sauvegardes Mac/<date> avant DrumSet`. Synchronise ensuite avec l'appareil : sur la MPC, chaque son arrive sur le pad de son numéro. Un DrumSet peut aussi être créé sur la MPC (MENU, Samples, « Créer un DrumSet ») : choisis alors « Un DrumSet créé sur la MPC… », il est lu par le réseau.

**Appareil…** (en haut à droite) : échange dans les deux sens avec une setlist du téléphone ou de la tablette.
- **Comparer** : chaque morceau est marqué *identique*, *différent* (avec le plus récent, et le détail : tempo, séquences, notes, niveaux, arrangement, piste audio, instruments, footswitch), *seulement sur l'appareil* ou *seulement sur le Mac*.
- **Les morceaux de l'appareil sont protégés** : par défaut, rien n'y est réécrit. Pour chaque morceau, la colonne Action propose de le garder, de **récupérer** la version de l'appareil sur le Mac (tes retouches), de la **remplacer** par celle du Mac ou d'**ajouter** un morceau du Mac. « Tout récupérer sur le Mac » remet le Mac à jour d'un coup. Ce qui est remplacé est d'abord sauvegardé.
- **Ajouter un projet Ableton à cette setlist…** : ouvre un fichier `.als`, AblejossLink le convertit en le calant sur la setlist de l'appareil — un son déjà présent (reconnu à son contenu) reprend sa ligne et ses réglages, les nouveaux sons vont sur des lignes libres, et les réglages de la setlist ne changent pas. Tu choisis sa place dans la setlist ; il est envoyé avec ses sons (et copié sur le Mac). S'il est déjà sur l'appareil (même nom, numéro devant compris), il n'est remplacé qu'après confirmation.

**Sauvegarder l'appareil sur le Mac…** (en haut à droite) : copie tout le dossier JossLink du téléphone ou de la tablette (morceaux, sons, setlists, kits, patterns) dans un nouveau dossier daté, par défaut `Musique/JossLink Sauvegardes`. Rien n'est modifié sur l'appareil. Fais Save dans JossLink avant : le morceau marqué ● n'est pas encore dans le dossier. Pour restaurer, recopie les fichiers voulus dans `Documents/JossLink` de l'appareil.

Structure attendue d'un projet : une piste MIDI **DRUM** (boîte à rythme) et une piste audio **AUDIO TRACK** (son en parallèle). Si les noms diffèrent, AblejossLink le signale et laisse choisir.

## MPC Live

Une MPC Live qui fait tourner JossLink est reconnue comme un appareil, à côté du téléphone, par le réseau (SSH) :
envoi, synchronisation dans les deux sens et sauvegarde marchent de la même façon, et rien n'y est remplacé sans
case cochée. Les morceaux vont dans `/data/mpcseq/JossLink` (même rangement que sur le téléphone).

- **Envoyer dans un groupe de la MPC…** : toute la setlist va dans un groupe, dont tous les morceaux partagent un seul DrumSet de 64 pads. Chaque son prend sa place habituelle (kick en A1, snare en A2…), un même son n'y est qu'une fois. Quand un autre son tient déjà cette place, tu choisis : garder les deux, prendre celui du groupe, ou le changer dans tout le groupe. Un morceau ou une setlist déjà dans le groupe n'est remplacé que si tu le coches.
- **Récupérer un morceau de la MPC vers Ableton…** : un morceau fait sur la MPC devient un nouveau projet Ableton Live 11 (ou plus récent) : tempo, clips et scènes, notes avec leur vélocité, arrangement, volumes, un Drum Rack avec un sample par pad. La basse et le synthé arrivent en deux pistes : les notes, à brancher sur l'instrument de ton choix, et le son enregistré par la MPC. Les effets de la MPC ne sont pas recréés ; quand la batterie en utilise, son enregistrement est ajouté sur une piste coupée. Rien n'est modifié sur la MPC.
- La MPC est cherchée sous le nom `mpc-live` (ou à l'adresse donnée par la variable `ABLEJOSS_MPC`).
- Clé SSH : `~/.ssh/mpcseq_ed25519` (ou celle de `ABLEJOSS_MPC_KEY`).

## Configuration

- macOS 11 ou plus récent, **Mac Apple Silicon** (M1, M2…). Java est inclus dans l'appli.
- La conversion audio utilise `afconvert`, fourni avec macOS.

## Compiler

Il faut un JDK 17+ (celui d'Android Studio est utilisé par défaut, sinon `JAVA_HOME`).

```bash
./build.sh
```

Le dossier `shared/` contient le code de JossLink utilisé pour la conversion (lecture des projets Ableton, format des morceaux). Pour le mettre à jour depuis une copie de JossLink :

```bash
./sync_from_josslink.sh /chemin/vers/JossLink
```

---

## English

**AblejossLink** converts Ableton Live projects into songs for [JossLink](https://github.com/Jean-Christophe79/JossLink), the Android drum machine / MIDI sequencer. It runs on macOS, Windows and Linux (Java included), reads a setlist folder (one Ableton project per song) and builds a small folder to copy to the phone or tablet.

- **With an arrangement**: the **DRUM** track becomes a JossLink song (the arrangement is cut into chained sequences); the **AUDIO TRACK** is trimmed, converted to FLAC and placed in sync.
- **Without an arrangement** (session clips only): each clip becomes a sequence in session mode, and Ableton **follow actions** become JossLink follow actions (play N times, then next / previous / first / last / jump / stop).
- Checks each project's structure, lets you pick the tracks, and maps every drum note to a JossLink instrument (remembered for the next songs).
- Sends to the phone / tablet over USB in one click (needs USB debugging and `adb`): new songs are added (and inserted into the device's setlist), songs already on the device are kept as they are unless you tick them to be replaced, and nothing is deleted.
- Adding a song to an already converted setlist: AblejossLink spots it, maps its pads like the other songs (left untouched), creates and sends only that song. « Ce morceau seul » does the same for any song picked in the list (new or already converted).
- **Device window**: compares a setlist on the phone / tablet with the computer copy (identical, different with details, only on one side); device songs are protected unless you choose to replace them; pull the device versions back, push or add songs, or add an Ableton project to a device setlist, mapped onto the setlist's existing instruments.
- Ableton projects are only read, never modified. The user interface is in French.

Download `AblejossLink.zip` from the [Releases](https://github.com/Jean-Christophe79/AblejossLink/releases) (Apple Silicon Mac, macOS 11+; first launch: right-click → Open). Build with `./build.sh` (JDK 17+).

## Licence

MIT — voir [LICENSE](LICENSE).
