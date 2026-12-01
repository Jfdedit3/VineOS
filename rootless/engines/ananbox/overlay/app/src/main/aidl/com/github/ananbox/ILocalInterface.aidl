package com.github.ananbox;
import android.os.IBinder;
interface ILocalInterface {
    int getPid();
    void onReceiveBinder(IBinder binder);
}
