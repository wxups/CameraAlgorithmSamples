# JNI linkage relies on the class name, native method names and the _id handle
# field staying intact in the consuming app's R8/ProGuard pass.
-keep class com.abupdate.aducam.ipp.ImagePostProcess { *; }
