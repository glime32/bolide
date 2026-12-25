<p align="center"><img src="docs/banner.png" alt="Bolide" width="100%"></p>

<p align="center"><img src="docs/demo.webp" alt="A bolide falls, digs a crater and leaves ores behind" width="100%"></p>
<p align="center"><sub>Real game footage, as a French player sees it: everybody reads the messages in their own language. The players are simulated.</sub></p>

Bolide drops a meteorite on your Paper or Folia server every now and then. Players get a warning and a boss bar with the distance. The rock falls, digs a crater, cools down, and its core can be mined. Ten minutes later the ground is back exactly as it was.

The crater is made of your own ground: earth in a meadow, sandstone in a desert, stone on a mountain.

No client mod, no resource pack, no other plugin needed. *[Version française plus bas.](#français)*

## Your map is safe

- A bolide only lands on open, natural ground. Trees, water, and anything a player built within the crater make it look elsewhere. If somebody builds there during the warning, it burns up. A plain pile of dirt or stone looks natural to it, and comes back like everything else.
- Protected land stays untouched. Bolide asks WorldGuard and GriefPrevention whether a stranger could build there, and gives up for a single protected block. It asks again right before the fall. To any other protection plugin, it announces the crater as an explosion: those that keep explosions out keep bolides out too. Checked with WorldGuard 7.0.22 and SimpleClaimSystem 1.13.6 on Paper and Folia, and with GriefPrevention 16.18.8 on Paper.
- The ground is saved to disk before the first block changes. If the server crashes with a crater open, it is closed at the next start.
- Nothing can be placed, broken, pushed or flooded inside the crater, apart from the core. Nothing gets lost and nothing gets duplicated.
- It never generates new chunks. When a hundred spots around a player are all too wet, too steep or built on, it tries again a minute later.
- It is light. Measured with eight simulated players on Paper 26.3 and a Ryzen 7 5700X: less than 1 ms per tick on average, even at the busiest moment. The first bolide after a restart takes 14 ms in its longest tick, the next ones less than 8 ms.

## Install

Paper or Folia 26.3, Java 25. Put `bolide-1.0.3.jar` in `plugins/` and restart. The default settings work as they are.

## Configuration

```yaml
schedule:
  every: 90m        # "off": only with /bolide launch
  players: 3        # nothing falls below this number of players online
  warning: 60s
landing:
  around: players   # or spawn
  min-distance: 80
  max-distance: 200
crater:
  radius: 7         # 5 to 10
  cools-in: 20s
  heals-after: 10m
core:               # what the core is made of, with the chance of each block
  raw_iron_block: 30
  diamond_ore: 8
heart:              # the block in the middle, and the reward for breaking it
  block: raw_gold_block
  commands:
    - give <player> netherite_scrap 1
journal: false      # true writes what the plugin does and why, to send with a bug report
```

Players read every message in the language of their own client: English or French. To add a language, copy `lang/en.yml` to `lang/de.yml` and translate it.

| Command | Needs `bolide.admin` |
|---|---|
| `/bolide` | time until the next one |
| `/bolide launch [10s]` | one near you, after a shorter warning if you give one |
| `/bolide launch here` | one right where you stand |
| `/bolide close` | close the crater now |
| `/bolide reload` | read the configuration again |

## Build

`./gradlew build`. The jar is in `build/libs/`.

## Commissions

I write custom plugins for Minecraft servers. Contact: [glime32.github.io/portfolio](https://glime32.github.io/portfolio).

MIT licence.

---

## Français

Bolide fait tomber une météorite de temps en temps sur votre serveur Paper ou Folia. Les joueurs sont prévenus et voient la distance dans une barre en haut de l'écran. Le rocher tombe, creuse un cratère, refroidit, et son noyau se mine. Dix minutes plus tard, le terrain est exactement comme avant. Le cratère prend la matière de votre sol : de la terre dans une prairie, du grès dans un désert, de la pierre sur une montagne.

Rien à installer côté joueur, ni pack de textures, ni autre plugin.

**Votre carte ne risque rien.** Un bolide ne tombe que sur un terrain naturel et dégagé : un arbre, de l'eau ou une construction dans la zone, et il cherche ailleurs. Si quelqu'un construit là pendant l'alerte, il se consume en vol. Un simple tas de terre ou de pierre lui paraît naturel, et revient comme le reste. Il ne touche pas aux terrains protégés : il demande à WorldGuard et à GriefPrevention si un inconnu pourrait y construire, et redemande juste avant la chute. Aux autres plugins de protection, il annonce le cratère comme une explosion : ceux qui bloquent les explosions chez eux bloquent aussi les bolides. Essayé avec WorldGuard 7.0.22 et SimpleClaimSystem 1.13.6 sur Paper et Folia, et avec GriefPrevention 16.18.8 sur Paper. Le terrain est enregistré sur le disque avant le premier bloc changé : si le serveur plante avec un cratère ouvert, il se referme au démarrage suivant. Dans le cratère, seul le noyau se casse, donc rien ne se perd et rien ne se duplique. Le plugin ne génère jamais de nouveaux chunks.

**Il est léger.** Mesuré avec huit joueurs simulés, sur Paper 26.3 et un Ryzen 7 5700X : moins de 1 ms par tick en moyenne, même au moment le plus chargé. Le premier bolide après un redémarrage prend 14 ms dans son tick le plus long, les suivants moins de 8 ms.

**Installer.** Paper ou Folia 26.3, Java 25. Mettez `bolide-1.0.3.jar` dans `plugins/` et redémarrez. Les réglages par défaut conviennent tels quels, et `config.yml` est commenté en français et en anglais. Chaque joueur lit les messages dans la langue de son jeu.

**Commandes** (permission `bolide.admin`) : `/bolide` donne l'heure du prochain, `/bolide launch` en lance un près de vous, `/bolide launch here` là où vous êtes, `/bolide close` referme le cratère, `/bolide reload` relit la configuration.

J'écris des plugins sur mesure pour serveurs Minecraft : [glime32.github.io/portfolio](https://glime32.github.io/portfolio).
