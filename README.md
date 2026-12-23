# DroidIDE

## APK বানানো
- Android Studio: ফোল্ডারটি খুলে Build > Build APK
- অথবা GitHub-এ সব ফাইল (.github ফোল্ডার সহ) আপলোড করুন, Actions ট্যাব থেকে APK নামান

## টার্মুক্স সেটআপ (একবারই)
1. F-Droid বা GitHub থেকে Termux ইন্সটল করুন
2. Termux-এ চালান:
   mkdir -p ~/.termux && echo "allow-external-apps=true" >> ~/.termux/termux.properties
   pkg update && pkg upgrade
3. Termux পুরো বন্ধ করে আবার খুলুন
4. সেটিংস > Apps > Termux > "Display over other apps" চালু করুন
5. DroidIDE-এর পারমিশন: Apps > DroidIDE > Permissions > Additional permissions > Run commands in Termux
