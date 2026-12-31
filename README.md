# Wavelord's Lexical Warrior

Slash words. Learn words. Become a Lexical Warrior.

- **Live Site (Netlify):** https://wavelord-lexical-warrior.netlify.app
- **Stack:** Stack B — Single-file Plain HTML + JS (`index.html`), Capacitor 6 (`capacitor.config.js`, `webDir: "www"`), Native Floating Buddy Overlay (`overlay/`).
- **Android Package / appId:** `com.wavelord.lexicalwarrior`

## Netlify Deploy
- Branch: `main`
- Build command: *(empty)*
- Publish directory: `.`
- No environment variables or API keys required.

## Android APK Build (GitHub Actions)
- Workflow: `.github/workflows/build-apk.yml`
- Builds `www/` first (`index.html` + `assets/` + `manifest.json` + `sw.js`), runs `npx cap sync android`, generates mipmap launcher icons with Pillow, removes `mipmap-anydpi-v26` adaptive icon overrides, applies `overlay/` Java & `AndroidManifest.xml`, and builds `wavelord-lexical-warrior-APK`.
