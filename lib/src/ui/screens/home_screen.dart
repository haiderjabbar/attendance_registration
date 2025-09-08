import 'dart:async';
import 'dart:convert';
import 'dart:io' show Platform;

import 'package:android_intent_plus/android_intent.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_nfc_kit/flutter_nfc_kit.dart';
import 'package:package_info_plus/package_info_plus.dart';
import 'package:permission_handler/permission_handler.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../services/teacher_service.dart';
import '../../models/teacher_model.dart';

class HomeScreen extends StatefulWidget {
  const HomeScreen({Key? key}) : super(key: key);

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> {
  static const platform = MethodChannel('com.attendance/lock');

  String _nfcResult = 'يجب الضغط على تسجيل الحضور';
  final TeacherService _teacherService = TeacherService();
  bool _isLoading = false;

  TeacherData? _currentTeacher;

  // SharedPreferences keys
  static const _kioskResumeKey = 'kiosk_resume_at_ms';
  static const _teacherCacheKey = 'last_teacher_json';
  static const _teacherTextKey = 'last_teacher_text';
  static const _teacherSavedAtKey = 'last_teacher_saved_at_ms';

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      await _loadCachedTeacher();
      _checkNotificationPermission();
      if (!await Permission.systemAlertWindow.isGranted) {
        await requestOverlayPermission();
      }
      await _stopInputGuard();
      // await _maybeEnsureKiosk();
      // await platform.invokeMethod('releaseHomeForAndGoHome', {'seconds': 300});

    });
  }

  // -------------------- SharedPreferences: Teacher cache --------------------
  int _toInt(dynamic v) => v is int ? v : int.tryParse(v?.toString() ?? '') ?? 0;

  Future<void> _loadCachedTeacher() async {
    final prefs = await SharedPreferences.getInstance();

    final cachedText = prefs.getString(_teacherTextKey);
    if (cachedText != null && cachedText.isNotEmpty) {
      setState(() => _nfcResult = cachedText);
    }

    final raw = prefs.getString(_teacherCacheKey);
    if (raw != null && raw.isNotEmpty) {
      try {
        final map = json.decode(raw) as Map<String, dynamic>;
        _currentTeacher = _mapToTeacherData(map);
      } catch (_) {}
    }
  }

  Future<void> _cacheTeacherData({
    required Map<String, dynamic> data,
    required int intervalSeconds,
  }) async {
    final prefs = await SharedPreferences.getInstance();
    final text = _formatTeacherText(data);

    await prefs.setString(_teacherCacheKey, json.encode(data));
    await prefs.setString(_teacherTextKey, text);
    await prefs.setInt(_teacherSavedAtKey, DateTime.now().millisecondsSinceEpoch);

    await _setKioskResumeForSeconds(intervalSeconds);
  }

  Future<void> _clearTeacherCache() async {
    final prefs = await SharedPreferences.getInstance();
    await prefs.remove(_teacherCacheKey);
    await prefs.remove(_teacherTextKey);
    await prefs.remove(_teacherSavedAtKey);
  }

  String _formatTeacherText(Map<String, dynamic> m) {
    print("_formatTeacherText");
    print(m);
    final userName = (m['userName'] ?? '').toString();
    final subject = (m['subject'] ?? '').toString();
    final startTime = (m['startTime'] ?? '').toString();
    final endTime = (m['endTime'] ?? '').toString();
    final duration = (m['duration'] ?? '').toString();
    final lessonNumber = (m['lessonNumber'] ?? '').toString();
    final currentTime = (m['currentTime'] ?? '').toString();

    return 'الاستاذ : $userName\n'
        'المادة: $subject\n'
        'وقت بداية الدرس: $startTime\n'
        'وقت نهاية الدرس: $endTime\n'
        'الفترة : $duration\n'
        'الدرس: $lessonNumber\n'
        'وقت تسجيل الحضور: $currentTime\n';
  }



  TeacherData _mapToTeacherData(Map<String, dynamic> m) => TeacherData(
    // Non-nullable Strings → provide a non-null fallback
    userName: (m['userName']?.toString() ?? ''),
    subject: (m['subject']?.toString() ?? ''),
    startTime: (m['startTime']?.toString() ?? ''),
    endTime: (m['endTime']?.toString() ?? ''),
    currentTime: (m['currentTime']?.toString() ?? ''),

    // Ints → parse safely
    duration: _toInt(m['duration']),
    breakDuration: _toInt(m['breakDuration'] ?? m['break_duration'] ?? m['breakTime']),
    lessonNumber: _toInt(m['lessonNumber']),
  );
  // -------------------------------------------------------------------------

  // ---------- kiosk gating (skip _ensureKiosk during interval) ----------
  Future<DateTime?> _getKioskResumeAt() async {
    final prefs = await SharedPreferences.getInstance();
    final ms = prefs.getInt(_kioskResumeKey);
    return (ms == null) ? null : DateTime.fromMillisecondsSinceEpoch(ms);
  }

  Future<void> _setKioskResumeForSeconds(int seconds) async {
    final prefs = await SharedPreferences.getInstance();
    final until = DateTime.now().add(Duration(seconds: seconds));
    await prefs.setInt(_kioskResumeKey, until.millisecondsSinceEpoch);
  }

  Future<void> _clearKioskResume() async {
    final prefs = await SharedPreferences.getInstance();
    await prefs.remove(_kioskResumeKey);
  }

  Future<void> _maybeEnsureKiosk() async {
    final resumeAt = await _getKioskResumeAt();
    print("resumeAtresumeAtresumeAtresumeAtresumeAtresumeAtresumeAt");
    print(resumeAt);
    if (resumeAt != null) {

      if (DateTime.now().isBefore(resumeAt)) {
        debugPrint('Skip kiosk until $resumeAt');
        return;
      } else {
        await _clearKioskResume();
        await _clearTeacherCache();
        setState(() {
          _currentTeacher = null;
          _nfcResult = 'يجب الضغط على تسجيل الحضور';
        });
      }
    }
    await _ensureKiosk();
  }
  // ---------------------------------------------------------------------

  Future<void> _stopInputGuard() async {
    try {
      await platform.invokeMethod('stopInputGuard');
    } catch (_) {}
  }

  Future<void> _ensureKiosk() async {
    try {
      final isOwner = await platform.invokeMethod<bool>('isDeviceOwner') ?? false;
      debugPrint('isDeviceOwner: $isOwner');

      if (isOwner) {
        // Force-whitelist this package for lock task
        final ok = await platform.invokeMethod<bool>('ensureLockTaskWhitelisted') ?? false;
        debugPrint('ensureLockTaskWhitelisted -> $ok');
      }

      final permitted =
          await platform.invokeMethod<bool>('isLockTaskPermitted') ?? false;
      debugPrint('isLockTaskPermitted -> $permitted');

      if (permitted) {
        await platform.invokeMethod('startLockTask');
      }
    } catch (e) {
      debugPrint('ensureKiosk error: $e');
    }
  }


  Future<void> startLockService({required int intervalSeconds}) async {
    try {
      await platform.invokeMethod('startLockService', {
        'interval': intervalSeconds,
      });
    } on PlatformException catch (_) {}
  }

  Future<void> stopLockService() async {
    try {
      await platform.invokeMethod('stopLockService');
    } on PlatformException catch (_) {}
  }

  Future<void> requestOverlayPermission() async {
    if (await Permission.systemAlertWindow.isGranted) return;

    if (Platform.isAndroid) {
      final pkg = (await PackageInfo.fromPlatform()).packageName;
      final intent = AndroidIntent(
        action: 'android.settings.action.MANAGE_OVERLAY_PERMISSION',
        data: 'package:$pkg',
      );
      await intent.launch();
    }
  }

  Future<void> _checkNotificationPermission() async {
    if (await Permission.notification.isDenied) {
      if (!mounted) return;
      showDialog(
        context: context,
        builder: (_) => AlertDialog(
          title: const Text("Allow Notifications"),
          content: const Text(
            "We use notifications to alert you before locking the screen.",
          ),
          actions: [
            TextButton(
              onPressed: () async {
                Navigator.pop(context);
                await Permission.notification.request();
              },
              child: const Text("Allow"),
            ),
          ],
        ),
      );
    }
  }
//--------------------------------------------------------------------------
  // Add this helper with your other platform calls
  Future<void> _openNfcSettingsFor({required int seconds}) async {
    // close the dialog first so it doesn't block UI
    if (mounted) {
      final nav = Navigator.of(context, rootNavigator: true);
      if (nav.canPop()) nav.pop();
    }
    try {
      final ok = await platform.invokeMethod<bool>(
        'releaseHomeForAndOpenNfcSettings',
        {'seconds': seconds},
      );
      if (ok != true) {
        if (!mounted) return;
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('تعذر فتح الإعدادات')),
        );
      }
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('فشل فتح الإعدادات: $e')),
      );
    }
  }
  //---------------------------------------------------------------------
  Future<void> _closeNfcDialogIfOpen() async {
    if (!mounted) return;
    final nav = Navigator.of(context, rootNavigator: true);
    if (nav.canPop()) {
      nav.pop();
      await Future.delayed(const Duration(milliseconds: 120));
    }
  }

  Future<void> _scanNfc() async {
    setState(() => _isLoading = true);

    Future<NFCTag> _pollOnce({required int seconds}) async {
      final fut = FlutterNfcKit.poll(
        iosMultipleTagMessage: 'ضع البطاقة على هذه الايقونه',
      );
      // Dart-side timeout (works regardless of plugin version)
      return await fut.timeout(Duration(seconds: seconds));
    }

    try {
      // Retry up to 3 times with growing timeouts
      final attempts = [15, 20, 25];
      NFCTag? tag;
      for (var i = 0; i < attempts.length; i++) {
        try {
          tag = await _pollOnce(seconds: attempts[i]);
          break; // success
        } on PlatformException catch (e) {
          final isTimeout = e.code == '408' ||
              (e.message?.toLowerCase().contains('timeout') ?? false);
          if (isTimeout && i < attempts.length - 1) {
            await FlutterNfcKit.finish().catchError((_) {});
            await Future.delayed(const Duration(milliseconds: 300));
            continue;
          }
          rethrow;
        } on TimeoutException {
          if (i < attempts.length - 1) {
            await FlutterNfcKit.finish().catchError((_) {});
            await Future.delayed(const Duration(milliseconds: 300));
            continue;
          }
          rethrow;
        }
      }

      if (tag == null || (tag.id?.isEmpty ?? true)) {
        throw PlatformException(code: 'NO_TAG', message: 'لم يتم التعرف على البطاقة');
      }

      final id = tag.id!;
      // === your existing fetch + UI + kiosk logic ===
      final teacherResponse = await _teacherService.fetchTeacherData(id);

      final data = <String, dynamic>{
        'userName': teacherResponse.data.userName,
        'subject': teacherResponse.data.subject,
        'startTime': teacherResponse.data.startTime,
        'endTime': teacherResponse.data.endTime,
        // 'duration': teacherResponse.data.duration,
        'duration': 2,
        'breakDuration': teacherResponse.data.breakDuration,
        'lessonNumber': teacherResponse.data.lessonNumber,
        'currentTime': teacherResponse.data.currentTime,
      };

      final intervalSeconds = (teacherResponse.data.duration ?? 0) * 60;
      //----------------------test
      // final data = <String, dynamic>{
      //   'userName': "محمد علي عباس",
      //   'subject': "الرياضيات",
      //   'startTime':"2025-08-23T09:00:00",
      //   'endTime': "2025-08-23T11:00:00",
      //   'duration': 2,
      //   'breakDuration': 15,
      //   'lessonNumber': 4,
      //   'currentTime':"2025-08-23T09:30:00",
      // };
      // final intervalSeconds = (1) * 60;
      //----------------------test


      setState(() => _nfcResult = _formatTeacherText(data));
      await _cacheTeacherData(data: data, intervalSeconds: intervalSeconds);

      await _closeNfcDialogIfOpen();

      if (mounted) setState(() => _isLoading = false);


      await Future.delayed(const Duration(seconds: 2));

      // optional service
      await startLockService(intervalSeconds: intervalSeconds);
      // jump to HOME for the interval (if you use this flow)
      var intervalSeconds2=intervalSeconds+12;
      print("intervalSeconds2");
      print(intervalSeconds2);
      //------------------------------------------- test
      await platform.invokeMethod('releaseHomeForAndGoHome', {
        'seconds': intervalSeconds2,
      });
      //------------------------------------------- test

    } on PlatformException catch (e) {
      if (e.code == '408' || (e.message?.toLowerCase().contains('timeout') ?? false)) {
        setState(() => _nfcResult = 'انتهت مهلة قراءة البطاقة. حاول مرة أخرى.');
      } else {
        setState(() => _nfcResult = 'خطأ NFC: ${e.message ?? e.code}');
      }
      await _closeNfcDialogIfOpen();
    } on TimeoutException {
      setState(() => _nfcResult = 'انتهت مهلة قراءة البطاقة. حاول مرة أخرى.');
      await _closeNfcDialogIfOpen();
    } catch (e) {
      setState(() => _nfcResult = 'حدث خطأ: $e');
      await _closeNfcDialogIfOpen();
    } finally {
      await FlutterNfcKit.finish().catchError((_) {});
      if (mounted) setState(() => _isLoading = false);
    }
  }



  @override
  Widget build(BuildContext context) {
    final screenSize = MediaQuery.of(context).size;

    return Scaffold(
      appBar: AppBar(title: const Text('تسجيل الحضور'), centerTitle: true),
      body: Stack(
        children: [
          Center(
            child: Column(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Text(
                  _nfcResult,
                  style: const TextStyle(fontSize: 16),
                  textAlign: TextAlign.center,
                ),
                const SizedBox(height: 24),
                ElevatedButton.icon(
                  icon: const Icon(Icons.nfc),
                  label: const Text('تسجيل الحضور'),
                  onPressed: () => _startNfcFlow(context, screenSize),
                ),
                const SizedBox(height: 12),
                // TextButton(
                //   onPressed: _maybeEnsureKiosk,
                //   child: const Text('إعادة تفعيل وضع الكشك'),
                // ),
                ElevatedButton.icon(
                  icon: const Icon(Icons.power_settings_new),
                  label: const Text('اعادة التشغيل'),
                  onPressed: () async {
                    try {
                      await platform.invokeMethod('rebootDevice');
                    } catch (e) {
                      debugPrint('shutdownDeviceRoot error: $e');
                    }
                  },
                ),

              ],
            ),
          ),
          if (_isLoading)
            Container(
              color: Colors.black45,
              child: const Center(child: CircularProgressIndicator()),
            ),
        ],
      ),
    );
  }

  void _startNfcFlow(BuildContext context, Size screenSize) async {
    try {
      final availability = await FlutterNfcKit.nfcAvailability;

      if (availability == NFCAvailability.disabled) {
        // NFC exists but is OFF → offer to open settings
        showDialog(
          context: context,
          barrierDismissible: true,
          builder: (_) => AlertDialog(
            title: const Text('NFC معطّل'),
            content: const Text('يرجى تفعيل الـ NFC للمتابعة.'),
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(context),
                child: const Text('إلغاء'),
              ),
              ElevatedButton(
                onPressed: () async {
                  // give, say, 2 minutes outside kiosk to enable NFC
                  await _openNfcSettingsFor(seconds: 120);
                },
                child: const Text('فتح إعدادات NFC'),
              ),
            ],
          ),
        );
        return;
      }

      if (availability != NFCAvailability.available) {
        setState(() => _nfcResult = 'NFC غير متاح: $availability');
        return;
      }
    } catch (e) {
      setState(() => _nfcResult = 'خطأ عند فحص NFC: $e');
      return;
    }

    // your existing dialog UI (hold card)...
    showDialog(
      context: context,
      barrierDismissible: false,
      builder: (dialogContext) {
        final s = MediaQuery.of(dialogContext).size;
        return Align(
          alignment: Alignment.topCenter,
          child: Material(
            type: MaterialType.transparency,
            child: SizedBox(
              width: s.width * 0.5,
              height: s.height * 0.55,
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Image.asset('assets/images/nfc_hold_card.jpg', fit: BoxFit.contain),
                  const SizedBox(height: 20),
                  const Text('ضع البطاقة على هذه الايقونه',
                      style: TextStyle(color: Colors.white), textAlign: TextAlign.center),
                ],
              ),
            ),
          ),
        );
      },
    );

    await _scanNfc();
  }

}
