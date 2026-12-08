# NativeSpawn resolves its external methods through the package and class names.
-keepclasseswithmembernames,includedescriptorclasses class com.jarves.mh.runtime.NativeSpawn {
    native <methods>;
}
