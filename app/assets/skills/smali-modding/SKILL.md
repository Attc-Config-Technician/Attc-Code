---
name: smali-modding
description: Reverse engineering et modding Android par smali — baksmali/smali, apktool, Xposed/LSPosed, patch de manifest et signature d'APK. À charger dès qu'une tâche touche au démontage d'un APK, à la lecture ou modification de bytecode DEX, à un patch de permission, un hook de méthode, la reconstruction et la signature d'un APK modifié.
---

# Smali modding (Attc Code)

Workflow de modding d'APK avec les outils `re_*` du serveur MCP `re`.

## Outils MCP `re_*`

| Outil | Rôle |
|---|---|
| `re_apk_list` | liste le contenu d'un APK (zip) |
| `re_apk_extract` | extrait un APK dans un dossier |
| `re_dex_classes` | liste les classes d'un `classes*.dex` (descripteur `Lcom/foo/Bar;`) |
| `re_dex_strings` | chaînes d'un DEX (filtre `query` possible) |
| `re_tools` | quels outils sont installés (apktool, jadx, baksmali, smali, java, apksigner…) |
| `re_smali_disasm` | `baksmali d <dex> -o <dir>` |
| `re_smali_asm` | `smali a <dir> -o <dex>` |
| `re_run` | passe une commande shell dans le guest (apt/pip/apktool/apksigner…) |

## Recette de modding

1. **Décompiler**
   ```bash
   apktool d -f -o work target.apk       # ou apktool d -r -s ...
   ```
   `re_apk_extract` + `baksmali d classes.dex -o smali` si pas d'apktool.

2. **Trouver le code** : `re_dex_classes`, `re_dex_strings query=...`,
   puis `grep -rn` dans `smali/` (ou `smali_classes2/`…).

3. **Modifier le smali** : opcodes classiques —
   `const/4 v0, 0x1` (true), `return v0`, changer un `if-eq` en `if-ne`,
   forcer une méthode à renvoyer une valeur, remplacer `invoke-*` par
   `nop` (12 octets NOP pour un invoke 3 registres, etc.).
   Vérifier les types de registres (`v`/`p`), `move-result*` après un
   `invoke`, et les `.locals`.

4. **Reconstruire** : `apktool b work -o mod.apk` ou
   `re_smali_asm dir=smali out=classes.dex` puis re-zip.

5. **Signer** (obligatoire sur Android) :
   ```bash
   keytool -genkeypair -keystore k.ks -alias a -keyalg RSA -keysize 2048 \
     -validity 10000 -storepass pass -keypass pass -dname "CN=mod"
   zipalign -f -p 4 mod.apk aligned.apk
   apksigner sign --ks k.ks --ks-pass pass:pass --out signed.apk aligned.apk
   apksigner verify --print-certs signed.apk
   ```

6. **Installer** : `adb install -r signed.apk` (ou via le téléphone).
   Une signature différente que l'app d'origine → désinstaller d'abord.

## Pièges

- `classes.dex` multiples (`classes2.dex`, `classes3.dex`…) : patcher le bon.
- Manifest binaire : `apktool` le décode ; sinon `androguard`.
- `android:debuggable="true"` / `android:extractNativeLibs` se modifient dans
  `AndroidManifest.xml` décodé.
- Éviter les NOP sauvages : une instruction de mauvaise longueur décale le
  flot d'octets et casse le `verify` de la VM.
- Toujours tester avec `apksigner verify` et un `adb logcat` filtré.
