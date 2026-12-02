param([int]$ProcId, [string]$Name = 'ui')
# 截取指定进程主窗口（PrintWindow），并输出窗口位置供后续点击定位
Add-Type -ReferencedAssemblies System.Drawing @"
using System;using System.Drawing;using System.Drawing.Imaging;using System.Runtime.InteropServices;
public class Shot3{
 [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
 [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr hdc, uint flags);
 [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr h,IntPtr a,int x,int y,int cx,int cy,uint f);
 [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
 [StructLayout(LayoutKind.Sequential)] public struct RECT{public int L,T,R,B;}
 public static string Cap(IntPtr h,string path){
   RECT rr; GetWindowRect(h,out rr);
   SetWindowPos(h,IntPtr.Zero,20,20,rr.R-rr.L,rr.B-rr.T,0x0040);
   SetForegroundWindow(h); System.Threading.Thread.Sleep(600);
   RECT r; GetWindowRect(h,out r);
   using(var bmp=new Bitmap(r.R-r.L,r.B-r.T,PixelFormat.Format32bppArgb)){
     using(var g=Graphics.FromImage(bmp)){
       IntPtr hdc=g.GetHdc(); bool ok=PrintWindow(h,hdc,2); g.ReleaseHdc(hdc);
       if(!ok){ g.CopyFromScreen(r.L,r.T,0,0,bmp.Size); }
     }
     bmp.Save(path,ImageFormat.Png);
   }
   return r.L+","+r.T+","+(r.R-r.L)+","+(r.B-r.T);
 }
}
"@
$p = Get-Process -Id $ProcId -ErrorAction SilentlyContinue
if (-not $p) { "进程不存在"; return }
$hwnd = $p.MainWindowHandle
if ($hwnd -eq [IntPtr]::Zero) {
  # 找该进程任意可见顶层窗口
  $hwnd = (Get-Process -Id $ProcId).MainWindowHandle
}
$out = [Shot3]::Cap($hwnd, (Join-Path (Join-Path $PSScriptRoot '..') ("out\$Name.png")))
"窗口位置(左,上,宽,高): $out"
