# Filtro Tinder

Due parti:
- **`docs/`** → GitHub Pages: grafica (`index.html`) e regole (`rules.json`: parole di partenza,
  tempi, come trovare il lavoro). Una modifica qui arriva sul telefono alla prossima apertura.
- **`app/`** → guscio Android con il servizio di accessibilità. Si reinstalla solo se cambia questa parte;
  ogni push qui crea da solo una nuova APK nelle *Releases*.

Comportamento: parola chiave trovata in lavoro o bio → chiede conferma prima del like;
lavoro non trovato → chiede; lavoro diverso → sinistra automatica. Tempi irregolari, pause lunghe,
stop dopo 40–70 profili o a ogni match.

## Prima installazione
1. Repository `Jeannevale/filtro` → Settings → Pages → *Deploy from a branch* → `main` / `/docs`.
2. Scarica l'APK: https://github.com/Jeannevale/filtro/releases/latest/download/FiltroTinder.apk
3. Impostazioni → Accessibilità → Filtro Tinder → attiva. Se è grigio: Info app → ⋮ →
   **Consenti impostazioni limitate**.

Le parole chiave che modifichi nell'app restano solo sul telefono, non nel repository.
