# Pom Grade — Android OMR Scanner (`android-scanner`)

> **ระบบตรวจข้อสอบ OMR ความแม่นยำสูงบน Android (Architecture Specification v6)**  
> **Pure Native Kotlin + OpenCV 4.9.0 + CameraX + Room Database + WorkManager**  
> **จัดทำโดย ครูสุวรรณษา เดชรักษา**

---

## 1. ฟีเจอร์หลัก (Features Overview)
* **โลโก้และไอคอน Pom Grade:** Adaptive Icon และ Launcher ครบทุกความละเอียดหน้าจอ (`mipmap-mdpi` – `xxxhdpi`)
* **กล้องกดชัตเตอร์เพื่อสแกน (Shutter Capture):** `ImageAnalysis` ตรวจเช็กกรอบมาร์กเกอร์ 4 มุมแบบเรียลไทม์ พอขึ้นกรอบสีเขียวกดปุ่มชัตเตอร์ตรงกลางเพื่อถ่ายและประมวลผลทีละแผ่น ไม่สแกนซ้ำอัตโนมัติโดยไม่ตั้งใจ
* **แสดงคะแนนทันทีหลังถ่าย (Instant Grading):**
  * ดึงเฉลยจากแท็บ `Protected_Keys` ใน Google Sheets มารอไว้ล่วงหน้าอัตโนมัติ (หรือกด **`ดึงเฉลยจาก Sheet`**)
  * **สแกนใบเฉลยด้วยกล้อง** (`สแกนใบเฉลย`) หรือกรอก/แก้ไขเฉลยในเมนู **`การตั้งค่าระบบ`** เพื่อบันทึกทั้งลงเครื่องและอัปขึ้น Google Sheets (`action=save_key`)
* **เลือกโหมดสแกนได้ 2 รูปแบบ:**
  1. **สแกนตามรหัส ID นักเรียน (`WITH_ID`):** ตรวจรหัส 5 หลัก + คำตอบ ส่งขึ้นแท็บ `Raw_Scans`
  2. **สแกนแบบไม่ฝนรหัส ID (`NO_ID`):** ข้ามรหัสนักเรียน ตั้งลำดับ `NOID-001`, `NOID-002` อัตโนมัติ และแยกส่งขึ้นแท็บ `NoID_Scans`
* **รองรับแม่แบบกระดาษคำตอบครบทุกแบบ (`TemplateFactory`):**
  * **Preset มาตรฐาน:** `20 ข้อ (1 คอลัมน์)`, `40 ข้อ (2 คอลัมน์)`, `40 ข้อ 5 ตัวเลือก`, `60 ข้อ (2 คอลัมน์)`, `80 ข้อ (4 คอลัมน์)`, `100 ข้อ (4 คอลัมน์)`
  * **กำหนดเองแบบอิสระ (Custom Layout):** ระบุจำนวนข้อ `1–120`, ตัวเลือก `2–6`, คอลัมน์ `1–4` คำนวณพิกัดมิลลิเมตรตรงกับหน้าเว็บ 100%
  * **นำเข้าไฟล์พิกัด JSON:** เลือกไฟล์ `template_coords_*.json` จากหน้าเว็บมาใช้งานและตรวจรับรองด้วย `TemplateValidator`

---

## 2. การปรับแก้มุมมองภาพ 2 ขั้นตอน (Two-Stage OMR Pipeline)
1. **Stage 1 (`MarkerDetector`):** ตรวจจับ Corner Fiducials 4 มุม (มุมบนซ้าย `14x14 mm`, อีก 3 มุม `8x8 mm`) ปรับหมุนภาพอัตโนมัติ (0°/90°/180°/270°) และ Perspective Warp สู่ระนาบมาตรฐาน `1000 x 1414 px`
2. **Stage 2 (`TimingTrackDetector` + `ScanlineInterpolator`):** หาเส้น Timing Tracks ซ้าย-ขวาของแต่ละแถว และหาจุดกึ่งกลางวงกลมด้วยสมการเชิงเส้น:
   $$\overset{\rightharpoonup}{P}_i(t) = (1 - t)\overset{\rightharpoonup}{P}_{L,i} + t \overset{\rightharpoonup}{P}_{R,i}$$
3. **Evaluation (`BubbleEvaluator` + `AnswerEncoder`):** แปลงค่าความเข้มวงกลมตามกฎ Margin Threshold (`-`, `*`, `?`, `A`–`F`)

---

## 3. โครงสร้างซอร์สโค้ด (`com.school.omrscanner`)
* `MainActivity.kt` — หน้าหลักแสดงสถานะเฉลย ตัวเลือกโหมดสแกน 1/2 ปุ่มดึง/สแกนเฉลย และยอดซิงค์
* `CameraActivity.kt` — กล้อง Preview + ImageCapture Shutter ปุ่มถ่าย คิดคะแนนทันที และโหมดสแกนใบเฉลย
* `SettingsActivity.kt` — ตั้งค่า Exam ID, GAS URL, แม่แบบกระดาษคำตอบ (Preset / Custom / JSON Import) และกรอกเฉลย
* `ReviewActivity.kt` — ตรวจทาน/แก้ไขคำตอบที่ไม่ชัดเจน (`?`, `*`) พร้อมคำนวณคะแนนใหม่
* `HistoryActivity.kt` — ประวัติการสแกน (แสดงป้าย `ไม่ใช้ ID` และ `%` คะแนน)
* `data/AnswerKeyManager.kt` — จัดการเฉลยออฟไลน์ ตรวจคะแนนทันที และ Sync กับ GAS (`keys` / `save_key`)
* `data/local/` — Room Database v2 (`ScanEntity`, `ScanDao`, `AppDatabase` พร้อม `MIGRATION_1_2`)
* `template/` — `TemplateModel`, `TemplateFactory`, `TemplateValidator`
* `sync/` — `SyncWorker`, `GasApiService`, `OkHttpProvider` (HTTP 302 Redirect + Bearer Token)

---

## 4. วิธี Build ไฟล์ APK
เปิดโฟลเดอร์ `android-scanner/` ใน Android Studio หรือรันคำสั่ง:
```powershell
cmd.exe /c "set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr&& gradlew.bat assembleDebug"
```
ไฟล์ APK ที่ได้อยู่ที่ `app/build/outputs/apk/debug/app-debug.apk` (คัดลอกไว้ที่โฟลเดอร์หลักชื่อ `PomGrade_v1.0.0_debug.apk`)

---
**จัดทำโดย ครูสุวรรณษา เดชรักษา**
