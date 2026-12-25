#!/usr/bin/env python3
# 用法: python3 make_manifest.py out/FCL-installer-v1.1.apk [notes]
# 生成 dist/latest.json（放到 OSS 根目录，App 用来自检更新）
import hashlib, json, os, re, shutil, sys

apk = sys.argv[1]
notes = sys.argv[2] if len(sys.argv) > 2 else ""
man = open("AndroidManifest.xml", encoding="utf-8").read()
version = re.search(r'android:versionName="([^"]+)"', man).group(1)
code = int(re.search(r'android:versionCode="(\d+)"', man).group(1))

data = open(apk, "rb").read()
info = {
    "name": "FCL-installer",
    "version": version,
    "versionCode": code,
    "file": "FCL-installer-v%s.apk" % version,
    "size": len(data),
    "sha256": hashlib.sha256(data).hexdigest(),
    "notes": notes,
}
os.makedirs("dist", exist_ok=True)
shutil.copy(apk, os.path.join("dist", info["file"]))
json.dump(info, open("dist/latest.json", "w", encoding="utf-8"), ensure_ascii=False, indent=2)
print(json.dumps(info, ensure_ascii=False, indent=2))
