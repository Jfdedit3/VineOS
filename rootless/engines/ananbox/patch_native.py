#!/usr/bin/env python3
from pathlib import Path
import sys
p=Path(sys.argv[1])/"app/src/main/cpp/libanbox.cpp"
s=p.read_text()
old='''    jclass parcel_clazz = FindClassOrDie(env, "android/os/Parcel");
    jfieldID  parcel_mNativePtr = GetFieldIDOrDie(env, parcel_clazz, "mNativePtr", "J");
    return (Parcel*) env->GetLongField(jparcel, parcel_mNativePtr);'''
new='''    jclass clazz=env->FindClass("android/os/Parcel");
    if(!clazz) { env->ExceptionClear(); return nullptr; }
    jfieldID field=env->GetFieldID(clazz,"mNativePtr","J");
    if(!field) { env->ExceptionClear(); return nullptr; }
    auto* p=reinterpret_cast<Parcel*>(env->GetLongField(jparcel,field));
    if(env->ExceptionCheck()) { env->ExceptionClear(); return nullptr; }
    return p;'''
assert old in s
s=s.replace(old,new,1)
s+='''
// Legacy parcel format for the pinned v0.0.2 guest.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_github_ananbox_Anbox_dumpLegacyParcel(JNIEnv* env,jobject,jobject jparcel,jstring target) {
    Parcel* p=getNativeParcelOrDie(env,jparcel);
    if(!p || !p->mData || !p->mObjects || !p->mDataSize ||
       p->mDataSize>1048576 || !p->mObjectsSize || p->mObjectsSize>32) return JNI_FALSE;
    for(size_t i=0;i<p->mObjectsSize;i++)
        if(p->mObjects[i]>=p->mDataSize || p->mDataSize-p->mObjects[i]<16) return JNI_FALSE;
    const char* raw=env->GetStringUTFChars(target,nullptr);
    if(!raw) return JNI_FALSE;
    std::string dst(raw),tmp=dst+".part";
    env->ReleaseStringUTFChars(target,raw);
    int fd=open(tmp.c_str(),O_WRONLY|O_CREAT|O_TRUNC|O_NOFOLLOW|O_CLOEXEC,0600);
    if(fd<0) return JNI_FALSE;
    uint64_t sizes[2]={(uint64_t)p->mDataSize,(uint64_t)p->mObjectsSize};
    bool ok=writeAll(fd,sizes,sizeof sizes)&&writeAll(fd,p->mData,p->mDataSize)
        &&writeAll(fd,p->mObjects,p->mObjectsSize*sizeof(binder_size_t))&&fsync(fd)==0;
    close(fd);
    if(ok&&rename(tmp.c_str(),dst.c_str())==0) return JNI_TRUE;
    unlink(tmp.c_str());
    return JNI_FALSE;
}
'''
old="    memcpy(path, pathStr, strlen(pathStr) + 1);"
assert old in s
s=s.replace(old,'''    if(strlen(pathStr)>=sizeof(path)) {
        env->ReleaseStringUTFChars(path_,pathStr);
        jclass exception=env->FindClass("java/lang/IllegalArgumentException");
        if(exception) env->ThrowNew(exception,"Ananbox path too long");
        return;
    }
    memcpy(path, pathStr, strlen(pathStr) + 1);''',1)
p.write_text(s)
