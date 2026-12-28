<div align="center">
<img src="docs/navi.gif" width="600" alt="Le carré Navi Now glisse, l'eau bouge et le bateau tangue">

# Navi Now

Dis « Navi now ». Demande. Navi le fait sur ton téléphone.
</div>

- **Il t'entend** : le mot de réveil est reconnu sur le téléphone, sans rien envoyer.
- **Il te reconnaît** : tu lis quelques phrases à l'installation, puis il ne répond plus qu'à ta voix. Tout reste sur le téléphone.
- **Il parle** : la conversation passe par Gemini Live, en temps réel.
- **Il agit** : il regarde l'écran, touche, écrit, fait défiler, ouvre des applis et des sites. Tu vois sa souris aller et cliquer.
- **Il joue** : aux échecs contre un bot, il mène la partie seul, sur le téléphone.
- **Il flotte** : le carré reste où tu le poses. Déplace-le, l'eau suit. Touche-le pour tout arrêter.

## Installer

1. Télécharge [navi-now.apk](navi-now.apk?raw=true) et ouvre-le. Il faut Android 12 ou plus (arm64).
2. Copie ta clé [Google AI Studio](https://aistudio.google.com/apikey), puis suis les boutons de l'appli.

**Xiaomi (HyperOS)** : si « Navi Now » est grisé dans Accessibilité, va dans Infos de l'appli › ⋮ › *Autoriser les paramètres restreints*, puis recommence.

## Ta clé et tes données

- La clé est chiffrée par le coffre matériel d'Android et n'est envoyée qu'à Google. Ce dépôt et l'APK publié n'en contiennent aucune.
- Le micro n'est transmis à Google qu'après « Navi now ». L'écran ne l'est que pendant une tâche.
- Ta voix apprise n'est qu'une suite de nombres, chiffrée sur le téléphone. Les enregistrements ne sont pas gardés. C'est un confort, pas un verrou : une voix proche, ou une copie de la tienne, peut passer.
- Navi ne tape jamais tes mots de passe, et demande avant de payer, publier ou supprimer.

## Compiler

```
./gradlew :app:assembleRelease          # Android SDK 36
./gradlew :core:test -PcoreOnly         # le cerveau seul, sans SDK
```

| Dossier | Contenu |
|---|---|
| `core/` | Agent, choix du modèle, échecs, physique de l'eau. Kotlin pur, testé. |
| `app/` | Service d'accessibilité, écoute, voix, interface. |

Helium pilote l'écran. S'il est saturé, Navi passe seul à un modèle plus rapide.

Merci à [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (mot de réveil), [3D-Speaker](https://github.com/modelscope/3D-Speaker) et [WeSpeaker](https://github.com/wenet-e2e/wespeaker) (reconnaissance de la voix) et [backdrop](https://github.com/Kyant0/AndroidLiquidGlass) (verre liquide), sous licence Apache 2.0.
