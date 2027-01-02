# 디버그 빌드에는 적용되지 않습니다. 릴리스 난독화가 필요할 때만 사용합니다.
-keep class com.rider.dualswitch.RideNotificationListener { *; }
-keep class com.rider.dualswitch.OverlayService { *; }
