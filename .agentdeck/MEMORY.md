<!-- agentdeck:memory v1 -->
# Mémoire — LubaOptimizer

<!-- Mémoire du projet tenue par AgentDeck : modifiable ici ou dans l'App. Seules les entrées validées sont transmises aux agents ; une entrée sans ligne de métadonnées est considérée comme validée. -->

## Décisions


## Conventions

- docs/ROBOT_TRIAL_PLAN.md : le gras est réservé aux libellés d'écran qui sont un tr("…") exact de app/src/main (intitulés du plan terminés par « : » ou « . », libellés sans tr ou formatés en italique/guillemets) ; la commande perl+grep de vérification est écrite dans le plan et doit rendre 0 MISSING après chaque modification.
  <!-- id=607b5d66-3597-4f9d-b7cc-c5a4223ddc75 statut=validee source=pilote:428e83b1 date=2026-11-05 -->

## Pièges

- Les titres de pages Service (enum ServicePage), les puces (PrimitiveKind, EditTool), les types d'événements du journal (TaskEventType) et certains libellés (« Black Box », « Transport », « Signal · MTU ») ne sont pas des tr("…") littéraux : un grep tr("libellé" ne les trouve pas.
  <!-- id=1b4f3b94-adaa-4ae3-8026-af22d3111149 statut=validee source=pilote:428e83b1 date=2026-11-05 -->

## Faits

- L'ESP32 a déjà passé des suivis au robot lors d'un essai Fold du 2026-11-02 (build de développement avant gateway-0.6.0, sans rapport daté) ; gateway-0.6.0 n'a jamais roulé sur le robot.
  <!-- id=beb48856-8d05-4754-859c-d4f22b487e18 statut=validee source=pilote:428e83b1 date=2026-11-05 -->

