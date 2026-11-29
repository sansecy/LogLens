#!/usr/bin/env bash
# LogLens VS Code 插件一键脚本：编译 → 打包 vsix → 卸载旧版 → 安装到本机 VS Code → 校验
# 用法：bash install.sh（在 vscode-plugin/ 目录或任意位置执行均可）
set -euo pipefail
cd "$(dirname "$0")"

EXT_ID="sansecy.logcatlens"

# ---- 定位 code CLI：PATH 优先，其次 macOS 默认安装位置 ----
if command -v code >/dev/null 2>&1; then
  CODE=code
elif [ -x "/Applications/Visual Studio Code.app/Contents/Resources/app/bin/code" ]; then
  CODE="/Applications/Visual Studio Code.app/Contents/Resources/app/bin/code"
else
  echo "错误：未找到 VS Code CLI（code）。请安装 VS Code 或将其 bin 目录加入 PATH。" >&2
  exit 1
fi
echo "==> VS Code CLI: $CODE"

# ---- 编译（扩展宿主 + webview）----
echo "==> 编译"
npm run compile

# ---- 打包 vsix（清掉旧产物，避免误装陈旧版本）----
echo "==> 打包 vsix"
rm -f ./*.vsix
npx @vscode/vsce package --no-dependencies --allow-missing-repository
VSIX=$(ls -t ./*.vsix | head -1)
echo "==> 产物: $VSIX"

# ---- 卸载旧版本（未安装过则忽略报错），再安装新版本 ----
if "$CODE" --list-extensions 2>/dev/null | grep -qi "^${EXT_ID}$"; then
  echo "==> 卸载旧版本 $EXT_ID"
  "$CODE" --uninstall-extension "$EXT_ID" || true
else
  echo "==> 未检测到旧版本，跳过卸载"
fi

echo "==> 安装 $VSIX"
"$CODE" --install-extension "$VSIX"

# ---- 校验安装结果 ----
echo "==> 安装结果:"
"$CODE" --list-extensions --show-versions | grep -i logcatlens
echo "==> 完成。正在运行的 VS Code 窗口需执行 Developer: Reload Window 后生效。"
