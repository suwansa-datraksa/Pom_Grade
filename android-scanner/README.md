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
* **นำเข้าภาพถ่ายจากเครื่อง (Gallery Photo Import):** เลือกรูปภาพกระดาษคำตอบหรือใบเฉลยจากแกลเลอรีได้ทั้งจากหน้าหลัก (`นำเข้าภาพถ่ายจากเครื่องเพื่อตรวจข้อสอบ`) และมุมขวาล่างในหน้ากล้อง (`เลือกรูป`) พร้อมหมุนตาม EXIF และลดขนาดอัตโนมัติ
* **ระบบเก็บ Log & Debug Snapshot:** `AppLogger` บันทึกลงไฟล์ (`filesDir/logs/pom_grade_omr.log`, Rolling 512 KB) + `adb logcat` (`PomGrade/*`) + Crash Handler และ `DebugSnapshotSaver` (เปิด/ปิดได้ในหน้าตั้งค่า) สำหรับดูหรือแชร์ภาพหลัง Warp พร้อมจุดวงกลมที่อ่านจริงผ่าน `FileProvider`

---

## 2. การปรับแก้มุมมองภาพ 2 ขั้นตอน (Two-Stage OMR Pipeline)
1. **Stage 1 (`MarkerDetector`):** ตรวจจับ Corner Fiducials 4 มุม (มุมบนซ้าย `14x14 mm`, อีก 3 มุม `8x8 mm`) ปรับหมุนภาพอัตโนมัติ (0°/90°/180°/270°) และ Perspective Warp สู่ระนาบมาตรฐาน `1000 x 1414 px`
2. **Stage 2 (`TimingTrackDetector` + `ScanlineInterpolator`):** หาเส้น Timing Tracks ซ้าย-ขวาของแต่ละแถว และหาจุดกึ่งกลางวงกลมด้วยสมการเชิงเส้น:
   $$\overset{\rightharpoonup}{P}_i(t) = (1 - t)\overset{\rightharpoonup}{P}_{L,i} + t \overset{\rightharpoonup}{P}_{R,i}$$
3. **Evaluation (`BubbleEvaluator` + `AnswerEncoder`):** แปลงค่าความเข้มวงกลมตามกฎ Margin Threshold (`-`, `*`, `?`, `A`–`F`)

---

## 3. โครงสร้างซอร์สโค้ด (`com.school.omrscanner`)
* `MainActivity.kt` — หน้าหลักแสดงสถานะเฉลย ตัวเลือกโหมดสแกน 1/2 ปุ่มดึง/สแกนเฉลย ปุ่มนำเข้าภาพถ่ายจากเครื่อง และยอดซิงค์
* `CameraActivity.kt` — กล้อง Preview + ImageCapture Shutter ปุ่มถ่าย คิดคะแนนทันที โหมดสแกนใบเฉลย และนำเข้าภาพถ่าย
* `SettingsActivity.kt` — ตั้งค่า Exam ID, GAS URL, แม่แบบกระดาษคำตอบ (Preset / Custom / JSON Import), กรอกเฉลย และเครื่องมือดู/แชร์ Log + Debug Snapshot
* `ReviewActivity.kt` — ตรวจทาน/แก้ไขคำตอบที่ไม่ชัดเจน (`?`, `*`) พร้อมคำนวณคะแนนใหม่ (แสดงตัวเลือกตามจำนวนจริงและรองรับรหัส `NOID-*`)
* `HistoryActivity.kt` — ประวัติการสแกน (แสดงป้าย `ไม่ใช้ ID` และ `%` คะแนน)
* `PomGradeApp.kt` — Application entry point เริ่มต้นระบบ `AppLogger` และ Crash Handler
* `data/AnswerKeyManager.kt` — จัดการเฉลยออฟไลน์ ตรวจคะแนนทันที และ Sync กับ GAS (`keys` / `save_key`)
* `data/local/` — Room Database v2 (`ScanEntity`, `ScanDao`, `AppDatabase` พร้อม `MIGRATION_1_2`)
* `template/` — `TemplateModel`, `TemplateFactory`, `TemplateValidator`
* `sync/` — `SyncWorker`, `GasApiService`, `OkHttpProvider` (HTTP 302 Redirect + Bearer Token)
* `util/` — `AppLogger.kt` (File + Logcat + Crash Logger) และ `DebugSnapshotSaver.kt` (สร้างภาพ PNG พร้อม Overlay พิกัด OMR)
* `res/xml/file_paths.xml` — ตั้งค่า `FileProvider` สำหรับแชร์ไฟล์ Log และภาพ Debug Snapshot

---

## 4. วิธี Build ไฟล์ APK
เปิดโฟลเดอร์ `android-scanner/` ใน Android Studio หรือรันคำสั่ง:
```powershell
cmd.exe /c "set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr&& gradlew.bat assembleDebug"
```
ไฟล์ APK ที่ได้อยู่ที่ `app/build/outputs/apk/debug/app-debug.apk` (คัดลอกไว้ที่โฟลเดอร์หลักชื่อ `PomGrade_v1.0.0_debug.apk`)

---

## 5. ประวัติการแก้ไขบัคและปรับปรุงความเสถียร (Bug Fixes & Improvements)
1. **แก้บัคสแกนข้อสอบ/สแกนใบเฉลยล้มเหลว (`Mat channels count (4)`):**
   * `MarkerDetector.kt`: เปลี่ยนการ Perspective Warp ให้ใช้ภาพ Grayscale 1 แชนเนล (`CV_8UC1`) เสมอ
   * `BubbleEvaluator.kt`: เพิ่มตัวแปลงภาพ 1 แชนเนลป้องกันความผิดพลาด พร้อมปรับเกณฑ์ความเข้มอัตโนมัติตามระดับความขาวของกระดาษในแต่ละพื้นที่
2. **เพิ่มความยืดหยุ่นเมื่อกล้องเอียงและรองรับหัวกระดาษโรงเรียนเพิ่มเติม:**
   * `MarkerDetector.kt`: ปรับขนาดภาพมาตรฐานก่อนประมวลผล (`maxDim = 1400`), ใช้ `minAreaRect` ร่วมกับการตรวจสอบความเข้มทึบภายในมาร์กเกอร์ + Otsu Fallback + คัดเลือกสี่เหลี่ยมนูน (Convex Quad Scoring) และ Warp พิกัดตรงตามศูนย์กลางมาร์กเกอร์จริง `(19,19)`, `(194,16)`, `(194,281)`, `(16,281)` mm
   * `ScannerOverlayView.kt`: วาดกรอบสี่เหลี่ยมสีเขียวตามมุมกระดาษที่ตรวจจับได้แบบเรียลไทม์บนหน้าจอกล้อง
3. **ป้องกันแอปเด้งหยุดทำงานเอง (Crash / Force Close / OOM):**
   * `CameraActivity.kt`: ลดขนาดภาพที่ถ่ายจาก `ImageCapture` ลงที่ `maxDim = 1600` เพื่อลดการใช้หน่วยความจำ (OOM), ครอบ `previewFiducialCheck()` ด้วย `try/catch/finally` และตัดการใช้ `.first { ... }` ที่เสี่ยง Error ในการจัดเรียงลำดับมุม
4. **ปรับการแสดงข้อความแจ้งเตือน Error ให้อ่านทันและชัดเจนขึ้น:**
   * `CameraActivity.kt`: ค้างข้อความสถานะด้านบน (`tvScannerStatus`) นาน `6 วินาที` และแสดงการ์ด Error สีแดงแบบค้างหน้าจอพร้อมปุ่ม `ปิด` (`cardLastResult`)
   * `MainActivity.kt`: แสดงคำเตือนเมื่อจำนวนข้อของเฉลยไม่ตรงกับจำนวนข้อของ Template ที่เลือกไว้
5. **ปรับปรุงการเชื่อมต่อ Google Apps Script และการจัดการค่าน้ำหนักคะแนน (`weights`):**
   * `OkHttpProvider.kt`: แปลงการ Redirect `HTTP 302` ไปยัง `googleusercontent.com` ให้เป็นเมธอด `GET` ป้องกัน `HTTP 405`
   * `SyncWorker.kt`: รองรับการซิงค์โดยไม่บังคับ Sign-in OAuth เมื่อ GAS Web App เปิดสิทธิ์การเข้าถึงแบบสาธารณะ (`Anyone`)
   * `SettingsActivity.kt`: อัปเดต `DEFAULT_GAS_URL` เป็น Deployment ล่าสุด และอัปเกรด URL เก่าจากเครื่องเดิมให้อัตโนมัติผ่าน `LEGACY_GAS_URLS`
   * `AnswerKeyManager.kt`: ใช้ array `weights` จาก JSON เป็นหลัก และตัดเครื่องหมายวงเล็บ `()` / `[]` ออกจากสตริง `weightsRaw` ก่อนแยกค่าคะแนน
6. **กันกรอบมุมหลุดจับขอบจอ/คีย์บอร์ดและปรับ Overlay ตรงจุดจริง:**
   * `MarkerDetector.kt`: เปลี่ยนเป็น `measurePrintedFiducialContrast()` ตรวจสอบว่าสี่เหลี่ยมดำมีขอบกระดาษขาวล้อมรอบอย่างน้อย 3 ด้าน เพื่อตัดขอบจอดำและคีย์บอร์ดออก, ตรวจสัดส่วนขนาดมุมเทียบขอบกระดาษและเช็กความสว่างพื้นที่ภายในแผ่น, ขยาย Pool เป็น 24 Candidates และจัดคะแนนตามรูปทรงเรขาคณิตจริง
   * `ScannerOverlayView.kt`: คำนวณการวาดกรอบสีเขียวและจุดมาร์กเกอร์ 4 มุมแบบ `PreviewView.ScaleType.FILL_CENTER` ให้ตรงตำแหน่งบนหน้าจอจริง
7. **เพิ่มความแม่นยำ Timing Track & วงกลมตัวเลือก และแก้หน้า Review:**
   * `TimingTrackDetector.kt`: แคบหน้าต่างค้นหาเป็น `3.8 mm` (ไม่ดึงเลขข้อมาปน), กรอง Outlier แนวแกน X ด้วย Median และใช้ Threshold ความดำแบบแปรผันตามความขาวกระดาษ (`p85`)
   * `BubbleEvaluator.kt` & `CameraActivity.kt`: ใช้รัศมีอ่านวงกลม `0.76x` ไม่ให้โดนเส้นขอบตัวอักษรไทย, แจ้งเตือนเมื่อ `timingResult.isValid` ไม่ผ่านแทนการฝืนตรวจ และคงความยาวเฉลยเต็มในหน้าต่างยืนยันเฉลย
   * `ReviewActivity.kt` & `activity_review.xml`: แสดงปุ่มตัวเลือกตามจำนวนจริงของ Template (เช่น `A–D` ไม่แสดง `E`/`F` เกิน) และปลดล็อกขีดจำกัด `maxLength="5"` ในโหมด `NO_ID` ให้แสดง `NOID-001` ได้ครบ
8. **เพิ่มระบบ Diagnostic Logger, Debug Snapshot และนำเข้าภาพถ่ายจากเครื่อง:**
   * `PomGradeApp.kt`, `AppLogger.kt`, `DebugSnapshotSaver.kt`, `AndroidManifest.xml`, `file_paths.xml`: บันทึก Log ลงไฟล์ + `adb logcat` + Crash Handler พร้อมดู/คัดลอก/แชร์/ล้าง Log และดูภาพ Debug Snapshot ได้ใน `SettingsActivity.kt`
   * `MainActivity.kt` & `CameraActivity.kt`: เพิ่มปุ่มนำเข้าภาพถ่ายจากเครื่องผ่าน `OpenDocument` (`decodeUriToUprightBitmap` จัดการ EXIF และลดขนาดอัตโนมัติ)
9. **เพิ่มความแม่นยำระบบ OMR ในมุมเอียงหนัก แสงสะท้อน รหัส ID และความนิ่งของการซิงก์:**
   * `TimingTrackDetector.kt`: อัปเกรดเป็น Full-Strip 1D Bar Detection (`detectStripBars`) + 1-to-1 / Pitch-Fitted RANSAC Row Matching (`matchBarsToRows`) รองรับระยะ Offset หัวกระดาษ (`+4.2 mm`) และแถบที่ขาดหายบางส่วน
   * `BubbleEvaluator.kt` & `CameraActivity.kt`: เปลี่ยนการวัดความเข้มวงกลมเป็น Continuous Soft-Darkness + Relative Mean Contrast, เพิ่ม Row-Relative Margin Rule และ Glare Guard Zone (`0.18–0.24`, `delta >= 0.08` → ติด `?` / `NEEDS_REVIEW`), ปรับรัศมีสุ่มช่องรหัส ID เป็นรัศมีด้านใน `0.74x` (`~7.4 px`) + กฎ 10-Row Column-Relative Contrast พร้อม Log วินิจฉัยรายหลัก
   * `TemplateFactory.kt`: เพิ่ม `computeAdjustedStudentIdColumns()` ชดเชยตำแหน่งแกน Y ของตารางรหัส ID เชิงเส้นจาก `TL` ถึงแถวแรกของ Timing Track จริง (แก้ปัญหาอ่านรหัสเลื่อน +1 หลักเมื่อกระดาษเอียง/โค้ง)
   * `MarkerDetector.kt`: เพิ่ม Perspective-Normalized Area Compensation (คำนวณ Projective Depth Weights เพื่อระบุ `TL` และตรวจสัดส่วนมุมเทียบกรอบได้แม่นยำแม้เอียงกล้องหนัก `40°–50°`), ผ่อนเกณฑ์รูปทรง/ขนาดสำหรับภาพเอียงและระยะถอยห่าง พร้อมคัดกรองวงกลมคำตอบ + มุมภายในกรอบ (`absCornerCos <= 0.58`) + ความสว่างขอบกระดาษ 4 ด้าน และปรับ `measurePrintedFiducialContrast` ให้วัดแถบกระดาษขาวตาม `halfW`/`halfH` จริงแบบ Relative Contrast (`innerMean < 165`) ทนแสงสะท้อนไฟเพดาน
   * `SyncWorker.kt` & `DebugSnapshotSaver.kt`: เปลี่ยนนโยบายคิวซิงก์เป็น `ExistingWorkPolicy.APPEND_OR_REPLACE` + จับ `CancellationException` ที่ระดับ Debug ไม่ให้ตัดการเชื่อมต่อกลางคัน และปรับข้อความหัวภาพ Debug Snapshot เป็น ASCII-safe

---
**จัดทำโดย ครูสุวรรณษา เดชรักษา**
