#!/bin/bash
# AndnuxVM 一键发布到 GitHub（源码 + APK Release）
# 用法：./publish.sh ghp_你的classic_token
# token 需要 repo 权限（Settings → Developer settings → Personal access tokens → Tokens (classic) → Generate new token → 勾选 repo）

set -e
TOKEN="$1"
if [ -z "$TOKEN" ]; then
  echo "用法: ./publish.sh <GitHub classic token (repo 权限)>"
  exit 1
fi

REPO="hetianming/gunyah-AndunxVM"
TAG="v3.1.07"
APK="releases/AndnuxVM-v3.1.07.apk"
cd "$(dirname "$0")"

# 无论成功失败，退出时都把 remote 恢复成不带 token 的干净地址
cleanup() {
  git remote set-url origin "https://github.com/${REPO}.git" 2>/dev/null || true
}
trap cleanup EXIT

echo "==> 1/3 推送源码到 $REPO (main)"
git remote set-url origin "https://oauth2:${TOKEN}@github.com/${REPO}.git"
git push -u origin main

echo "==> 2/3 创建 Release $TAG"
BODY="AndnuxVM ${TAG}

本次更新（v3.0.93 → v3.1.07）：
- 全新桌面图标：重绘自适应图标，补齐 hdpi/mdpi/xhdpi/xxhdpi/xxxhdpi 五档 ic_launcher 与前景层
- 新增虚拟机自定义配置：CPU 1–8 核滑杆、内存 2048–8192MB、虚拟网卡/声卡/触摸/自动全屏、硬盘/光盘优先引导，支持取消/确定
- 设置页改为 Activity 内全屏覆盖层，去掉状态栏分隔线与顶部空白；配置弹窗带进入/退出动画，状态栏融入 APP 主题
- iOS27 风格界面：白卡黑字、液态玻璃、iOS 字体；Linux/Windows 使用说明已同步新增项
- Windows 启动三模式（PE 装系统 / ISO 启动 / 系统盘直启）各自独立
- 修复自定义配置设 6 核仍显示 4 核的问题
- 老系统兼容：弱化 crosvm binder 符号，修复部分 Android 找不到 so 导致的黑屏
- 延续 vmpkg 备份恢复、GPU 显示模式等

高通 Gunyah + crosvm 运行 Linux ARM64，详见 README。"
REL=$(curl -sS -X POST -H "Authorization: Bearer ${TOKEN}" -H "Accept: application/vnd.github+json" \
  "https://api.github.com/repos/${REPO}/releases" \
  -d "$(python3.11 -c "import json,sys; print(json.dumps({'tag_name':sys.argv[1],'name':'AndnuxVM '+sys.argv[1],'body':sys.argv[2],'draft':False,'prerelease':False}))" "$TAG" "$BODY")")
UPLOAD_URL=$(echo "$REL" | python3 -c "import sys,json; d=json.load(sys.stdin); print(d.get('upload_url','').split('{')[0])" 2>/dev/null)
if [ -z "$UPLOAD_URL" ]; then
  echo "创建 Release 失败: $(echo "$REL" | head -c 300)"
  exit 1
fi

echo "==> 3/3 上传 APK"
curl -sS -X POST -H "Authorization: Bearer ${TOKEN}" -H "Content-Type: application/octet-stream" \
  "${UPLOAD_URL}?name=AndnuxVM-${TAG#v}.apk" --data-binary "@${APK}" \
  | python3 -c "import sys,json; d=json.load(sys.stdin); print('APK:', d.get('browser_download_url') or d.get('message'))"

echo "==> 完成: https://github.com/${REPO}/releases/tag/${TAG}"
