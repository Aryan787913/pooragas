# How to push this repo (for whoever does the push)

This folder is the complete PooraGas repository. Push it as it is.

1. Create an empty GitHub repo named `PooraGas` under `Aryan787913` (no README, no .gitignore, no licence).
2. From this folder:

```
git init
git add .
git commit -m "PooraGas - iQOO Builders Cup 2026 Round 2 prototype"
git branch -M main
git remote add origin https://github.com/Aryan787913/PooraGas.git
git push -u origin main
```

Rules:
- Do not add `local.properties`, `.env`, keystores or any API key. `.gitignore` already blocks them.
- Do not change any file under `app/src/main/`.
- `gradlew` must stay executable (`git update-index --chmod=+x gradlew` if needed).
