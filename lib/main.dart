import 'package:attendance_registration/src/ui/screens/splash_screen.dart';
import 'package:flutter/material.dart';
import 'src/ui/screens/home_screen.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const KioskApp());
}

class KioskApp extends StatelessWidget {
  const KioskApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'attendance_registration',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(useMaterial3: true, colorSchemeSeed: Colors.blue),
      home: const SplashScreen(
        duration: 4,
        nextPage: HomeScreen(),
      ),
    );
  }
}
