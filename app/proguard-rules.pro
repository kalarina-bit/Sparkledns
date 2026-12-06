# File names and line numbers stay in stack traces, names are obfuscated. To read a crash
# report, build the same release (builds are reproducible) and run
#   retrace app/build/outputs/mapping/release/mapping.txt crash.txt
-keepattributes SourceFile,LineNumberTable

# Shizuku starts the firewall shell by class name, through its no-argument constructor
-keep class cc.skysparkle.sparkledns.ShizukuShellService { <init>(); }
