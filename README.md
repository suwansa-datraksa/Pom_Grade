# Pom Grade — Production-Grade Hybrid OMR Exam System

> **Architecture Specification v6**  
> Pure Native Android (Kotlin + OpenCV) OMR Scanner + Static Web Console (GitHub Pages) + Google Apps Script Cloud Backend  
> **จัดทำโดย ครูสุวรรณษา เดชรักษา**

---

## สรุปภาพรวมของโครงการ (Project Overview)
**Pom Grade** คือระบบตรวจข้อสอบและวิเคราะห์กระดาษคำตอบ OMR ความแม่นยำสูงแบบไฮบริด ประกอบด้วย 3 องค์ประกอบหลักตามสถาปัตยกรรม **Architecture Specification v6**:

1. **`android-scanner/` (แอปพลิเคชัน Android — Native Kotlin + OpenCV):**
   * กล้องแบบ **กดปุ่มชัตเตอร์เพื่อถ่ายสแกนทีละแผ่น** พร้อมกรอบตรวจจับมุมกระดาษ 4 จุด (`MarkerDetector`) แบบเรียลไทม์
   * ปรับแก้มุมมองภาพ 2 ขั้นตอน (Stage 1: Global 4-Corner Homography + Stage 2: Dual-Sided Timing Track Interpolation $\overset{\rightharpoonup}{P}_i(t) = (1-t)\overset{\rightharpoonup}{P}_{L,i} + t\overset{\rightharpoonup}{P}_{R,i}$)
   * **ดึงเฉลยมารอไว้ล่วงหน้า** จาก Google Sheets (`Protected_Keys`) และ **สแกนใบเฉลยด้วยกล้อง** เพื่ออัปโหลดเข้าชีตได้โดยตรง พร้อม **คำนวณและแสดงคะแนนทันที** หลังถ่าย
   * **โหมดสแกน 2 รูปแบบ:**
     1. **สแกนตามรหัส ID นักเรียน (ปกติ):** เก็บข้อมูลในแท็บ `Raw_Scans` และสรุปรายห้องใน `Room_XXX`
     2. **สแกนแบบไม่ฝนรหัส ID:** ไม่บังคับฝนรหัส 5 หลัก ตั้งเลขแผ่นกำกับอัตโนมัติ (`NOID-001`, ...) และ **แยกเก็บเข้าแท็บ `NoID_Scans`**
   * **รองรับกระดาษคำตอบทุกรูปแบบ:** Preset มาตรฐาน (`20 / 40 / 40 (5 ตัวเลือก) / 60 / 80 / 100 ข้อ`), **กำหนดเองแบบอิสระ (Custom Layout: 1–120 ข้อ, 2–6 ตัวเลือก, 1–4 คอลัมน์)**, และ **นำเข้าไฟล์พิกัด JSON (`template_coords_*.json`)**
   * บันทึกแคชออฟไลน์ใน Room Database v2 และซิงค์เบื้องหลังด้วย WorkManager + OkHttp OAuth 2.0 Bearer Token (จัดการ HTTP 302 Redirect)
   * **นำเข้าภาพถ่ายจากเครื่อง & วินิจฉัยระบบ:** นำเข้ารูปภาพจากแกลเลอรีเพื่อตรวจข้อสอบ/สแกนใบเฉลยได้โดยตรง, บันทึก Log ลงไฟล์ + `adb logcat` + Crash Handler (`AppLogger`), และเปิด/ปิด **Debug Snapshot** ดูหรือแชร์จากหน้าตั้งค่าได้
   * ไฟล์ติดตั้งพร้อมใช้งาน: `PomGrade_v1.0.0_debug.apk` (มาพร้อมไอคอน Pom Grade)

2. **`web-console/` (เว็บคอนโซล & เครื่องมือสร้างกระดาษคำตอบ — Static Web / GitHub Pages):**
   * **หน้าแดชบอร์ด (`index.html`):** เชื่อมต่อ Google Sheets API v4 แบบ Read-Only ในหน่วยความจำผ่าน Google Identity Services (GIS) ในรูปแบบหน้าต่าง Pop-up (เลือกชุดข้อสอบล่าสุดให้อัตโนมัติ), แสดงกลุ่มรหัสที่ยังไม่ลงทะเบียน (`UNKNOWN_STUDENT`), แท็บ **`ผลสแกนไม่ใช้รหัส ID (NoID_Scans)`** + Export CSV, Heatmap, ค่า KR-20 และ Item Analysis (`p`, `D`, ตัวลวง **`A–F`**)
   * **เครื่องมือสร้างกระดาษคำตอบ PDF (`template-generator.html`):** สร้างไฟล์ PDF A4 มาตราส่วน 100% พร้อม **ฟอนต์ภาษาไทย TH Sarabun ในตัว** ช่องกรอกชื่อ-สกุล/ชั้น/เลขที่/ห้อง/วันที่ ตารางฝนรหัส 5 หลัก ตัวเลือกภาษาไทย (`ก, ข, ค, ง, จ, ฉ`), อังกฤษ (`A-F`), ตัวเลข (`1-6`), Preset สูงสุด **100 ข้อ (4 คอลัมน์)**, โหมด **Custom Layout (1–120 ข้อ)** และปุ่มส่งออกไฟล์พิกัด JSON
   * หน้าเว็บออนไลน์: [https://suwansa-datraksa.github.io/Pom_Grade/](https://suwansa-datraksa.github.io/Pom_Grade/)

3. **`gas-backend/` (คลาวด์แบ็กเอนด์บน Google Apps Script V8):**
   * จัดเก็บข้อมูลแบบ Append-only ลง `Raw_Scans` และแยก `NoID_Scans` พร้อมตัดข้อมูลซ้ำด้วย Bounded Window Query (`scan_id` ใน 5,000 แถวล่าสุด)
   * รองรับ API สำหรับจัดการเฉลย (`doGet?action=keys` และ `doPost action=save_key` ในแท็บ `Protected_Keys`)
   * สร้างแท็บ `Index` และแท็บห้องเรียน `Room_XXX` อัตโนมัติด้วยสูตรไดนามิก `FILTER` / `MAP` / `LAMBDA`

---

## โครงสร้างโปรเจกต์ (Repository Structure)
```text
Pom Grade/
├── .github/workflows/deploy.yml      # CI/CD Automated Tests (Node.js)
├── .gitignore
├── index.html                        # หน้า Redirect ไปยัง web-console/index.html พร้อม Favicon Pom Grade
├── package.json
├── PomGrade_v1.0.0_debug.apk         # ไฟล์ติดตั้ง Android APK ล่าสุด (มีไอคอนและฟีเจอร์ครบชุด)
├── README.md
├── run_all_tests.js                  # ตัวรันชุดทดสอบรวม 4 โมดูล (38/38 Tests)
├── To Do.txt                         # รายการสิ่งที่อยากทำเพิ่ม / บัครอแก้ไข
├── docs/
│   └── architecture.md               # เอกสารสถาปัตยกรรมระบบ v6 ฉบับสมบูรณ์
├── gas-backend/                      # Google Apps Script Cloud Backend
│   ├── Code.js
│   ├── appsscript.json
│   ├── README.md
│   └── tests/gas_backend.test.js     # Unit Tests (14/14 Passed)
├── android-scanner/                  # แอปสแกน OMR Android รุ่นใช้งานจริง (Kotlin + OpenCV)
│   ├── README.md
│   ├── test_phase4_sync.js           # Persistence & 302 Redirect Tests (3/3 Passed)
│   └── app/src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/school/omrscanner/
│       │   ├── MainActivity.kt, CameraActivity.kt, ReviewActivity.kt, HistoryActivity.kt, SettingsActivity.kt, PomGradeApp.kt
│       │   ├── auth/GoogleAuthProvider.kt
│       │   ├── data/ (AnswerKeyManager.kt + local/{AppDatabase, ScanDao, ScanEntity}.kt)
│       │   ├── omr/ (MarkerDetector, TimingTrackDetector, ScanlineInterpolator, BubbleEvaluator, AnswerEncoder)
│       │   ├── sync/ (SyncWorker, GasApiService, OkHttpProvider)
│       │   ├── template/ (TemplateFactory, TemplateModel, TemplateValidator)
│       │   ├── ui/ScannerOverlayView.kt
│       │   └── util/ (AppLogger, DebugSnapshotSaver)
│       └── res/ (mipmap-*, drawable-nodpi/, layout/, raw/, values/, xml/file_paths.xml)
├── android-app/                      # ซอร์สโค้ดต้นแบบ OMR ระยะแรก (ดูโมดูลใช้งานจริงได้ที่ android-scanner/)
├── web-console/                      # Static Web Console & OMR PDF Generator (GitHub Pages)
│   ├── index.html                    # แดชบอร์ดวิเคราะห์ผลสอบ (GIS Pop-up + KR-20 + Heatmap)
│   ├── template-generator.html       # ระบบออกแบบ PDF กระดาษคำตอบ A4 + Export JSON
│   ├── style.css
│   ├── favicon.png
│   ├── assets/icon.png               # ไอคอน Pom Grade สำหรับเว็บ
│   ├── js/ (app, auth, sheets-client, analytics, config, pdf-generator, thai-font)
│   ├── tests/ (test_pdf_generator.js, test_analytics.js)
│   └── README.md
└── อื่นๆ/                             # คู่มือติดตั้ง Step-by-Step ภาษาไทย & แผนผังไฟล์
```

---

## แหล่งข้อมูล Google Spreadsheet
* **Spreadsheet ID:** `1KcL20IBw5r36ODy9lcsBal6SmeZ9rRitctotZfwJKH4`
* **Spreadsheet URL:** [https://docs.google.com/spreadsheets/d/1KcL20IBw5r36ODy9lcsBal6SmeZ9rRitctotZfwJKH4/edit](https://docs.google.com/spreadsheets/d/1KcL20IBw5r36ODy9lcsBal6SmeZ9rRitctotZfwJKH4/edit)

---

## การรันชุดทดสอบรวม (Automated Test Suite)
```bash
node run_all_tests.js
```
* **Phase 1 (`gas-backend/tests/gas_backend.test.js`):** 14/14 Passed (`Raw_Scans`, `NoID_Scans`, `Protected_Keys` get/save, `Room_XXX` TEXT formula auto-provisioning, header self-healing, authoritative grading, Unicode Exam ID)
* **Phase 2 (`web-console/tests/test_pdf_generator.js`):** 13/13 Passed (Fiducials, Timing Tracks, Presets 20/40/60/100Q & Custom 120Q, JSON Schema, PDF buffer)
* **Phase 4 (`android-scanner/test_phase4_sync.js`):** 3/3 Passed (HTTP 302 Auth Redirect & Sync state transitions)
* **Phase 5 (`web-console/tests/test_analytics.js`):** 8/8 Passed (KR-20, Item Difficulty $p$, Discrimination $D$, 6-Choice Distractors `A–F`)

---

## อัปเดตและการแก้ไขบัคล่าสุด (Recent Bug Fixes)
* **Android OMR Scanner (`android-scanner`):**
  * แก้บัค `Mat channels count (4)` ด้วยการ Warp ภาพ 1 แชนเนล Grayscale, เพิ่มความยืดหยุ่นเมื่อกล้องเอียง, ปรับ `TimingTrackDetector`/`BubbleEvaluator` ความแม่นยำสูง, ป้องกัน App Crash/OOM, แสดงการ์ด Error สีแดงค้าง 6 วินาที, แก้การ Redirect `HTTP 302` (`GET`), ซิงค์โดยไม่บังคับ OAuth, อัปเดต URL GAS พร้อม Migrate URL เก่าอัตโนมัติ และตัดวงเล็บ `()` ในค่า `weights`
  * เพิ่มการตรวจสอบขอบกระดาษขาวรอบมุมดำ (`measurePrintedFiducialContrast`) กันกรอบหลุดไปจับขอบจอ/คีย์บอร์ด, ปรับ `ScannerOverlayView` ให้ตรงตาม `FILL_CENTER`, แก้หน้า `ReviewActivity` ไม่ให้แสดง `E`/`F` เกินในชุด 4 ตัวเลือกและไม่ตัดรหัส `NOID-001`
  * เพิ่มระบบ **Diagnostic Logger** (`AppLogger` + `adb logcat` + Crash Handler), **Debug Snapshot** (เลือกเปิด/ปิดและดู/แชร์ได้ในหน้าตั้งค่า), และระบบ **นำเข้าภาพถ่ายจากเครื่อง** ทั้งหน้าหลักและหน้ากล้อง — ดูรายละเอียดทั้งหมดใน [`android-scanner/README.md`](android-scanner/README.md)
  * อัปเกรดความแม่นยำ OMR ทนมุมเอียงหนักและแสงสะท้อน: `TimingTrackDetector` (Full-Strip + RANSAC), `BubbleEvaluator` (Soft-Darkness + Glare Guard Zone + ID รัศมี `0.74x` และ 10-Row Column-Relative Contrast), `TemplateFactory` (Row-0 Y-interpolation ตาราง ID), `MarkerDetector` (Projective Perspective Compensation + Relative Contrast White Ring + Preview False-Quad Guards), และ `SyncWorker` (`APPEND_OR_REPLACE`) — ดูรายละเอียดทั้งหมดใน [`android-scanner/README.md`](android-scanner/README.md)
* **Google Apps Script Backend (`gas-backend`):** ปรับ `RE_EXAM` ให้รองรับตัวอักษร Unicode/ภาษาไทย เช่น `ว32104`, แก้สูตร `Room_XXX` เป็น `TEXT(..., "00000")` แก้ปัญหา Number vs Text Type Mismatch พร้อมอัปเกรดแท็บเดิมและเพิ่ม Dropdown `B1`, ซ่อมหัวตาราง `Students` / `Protected_Keys!D1`, ซิงก์ `Exams` และตรวจคะแนนทวนซ้ำบนเซิร์ฟเวอร์ — ดูรายละเอียดใน [`gas-backend/README.md`](gas-backend/README.md) (Unit Test 14/14)
* **Web Console Dashboard (`web-console`):** แก้ปุ่มล่องหนในตารางและ Modal (`btn-outline-dark`), ดึง `NoID_Scans` มาแสดงแท็บแยก + ส่งออก CSV, แสดงกลุ่มรหัสที่ยังไม่ลงทะเบียนชื่อ (`UNKNOWN_STUDENT`) ให้ KPI ตรงกับ Item Analysis, เพิ่มป้ายระบุชุดข้อสอบ/จำนวน $N$ บนการ์ด KR-20/Heatmap, และรองรับตัวเลือก `A–F` (6 ตัวเลือก) — ดูรายละเอียดใน [`web-console/README.md`](web-console/README.md) (Unit Test 8/8)

---
**จัดทำโดย ครูสุวรรณษา เดชรักษา**
