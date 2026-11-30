# PC 端 ffmpeg 说明

桌面端用 ffmpeg 解码手机发来的 H.264/H.265 码流（比 JPEG 直传省 10 倍带宽、帧率更高）。

## 安装包里已内置

`VANTA-PC-*-Setup.exe` 已打包 `ffmpeg.exe`（约 105 MB，ffmpeg 9.1），装完即用，无需额外操作。

## 自己构建时怎么拿 ffmpeg

```powershell
# 下载 Windows essentials 构建（约 114 MB）
curl.exe -L -o tools\ffmpeg\ffmpeg.zip https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip
Expand-Archive tools\ffmpeg\ffmpeg.zip -DestinationPath tools\ffmpeg\x -Force
Copy-Item (Get-ChildItem tools\ffmpeg\x -Recurse -Filter ffmpeg.exe | Select-Object -First 1).FullName tools\ffmpeg\ffmpeg.exe
```

没有这个文件时：

- `build.ps1 -Pc` 照常产出 `vanta-pc.jar`，只是运行时走 JPEG 直传；
- `build.ps1 -Installer` 会提示「安装包不含解码器」，安装包小很多（约 34 MB）。

## 便携版（不装安装包）

把 `ffmpeg.exe` 放到 `vanta-pc.jar` 同目录，或加入 PATH 即可；也可以在「设置 → 画面解码」里手动切换自动 / ffmpeg / JPEG。