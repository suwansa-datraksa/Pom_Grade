# Static Web Console & PDF Generator (`web-console`)

> **Pom Grade — ระบบบริหารจัดการและสร้างกระดาษคำตอบ OMR (Architecture Specification v6)**  
> **Static Web Application บน GitHub Pages พร้อม Google Identity Services (GIS) & TH Sarabun Vector PDF**  
> **จัดทำโดย ครูสุวรรณษา เดชรักษา**

---

## 1. ภาพรวมระบบ (System Overview)

โฟลเดอร์ `web-console/` ประกอบด้วย 2 หน้าจอหลักในรูปแบบ **Pure Static Web Application**:

### 1.1 แดชบอร์ดวิเคราะห์ผลการสอบ (`index.html`)
* **Google Identity Services (GIS Pop-up Modal):** ซ่อนการตั้งค่า Client ID และสถานะการเชื่อมต่อ Read-Only ไว้ในหน้าต่าง Pop-up (เปิดจากปุ่ม **`การเชื่อมต่อ (GIS)`** ด้านบน) เพื่อให้หน้าจอหลักสะอาดตา
* **Google Sheets API v4 (In-Memory):** ดึงข้อมูลจากแท็บ `Raw_Scans`, `NoID_Scans`, `Students` และ `Protected_Keys` มาประมวลผลในหน่วยความจำของเบราว์เซอร์โดยไม่ผ่านเซิร์ฟเวอร์คนกลาง
* **แสดงผลครบทั้งผลสแกนมี ID, ยังไม่ลงทะเบียน และโหมดไม่ใช้ ID (`NoID_Scans`):** แสดงกลุ่มรหัสที่สแกนแล้วแต่ยังไม่มีชื่อใน `Students` (`UNKNOWN_STUDENT`) ให้ตรวจสอบได้ในภาพรวมพร้อมอัปเดต KPI ให้ตรงกัน และเพิ่มแท็บ **`ผลสแกนไม่ใช้รหัส ID`** พร้อมปุ่มส่งออก CSV แยกต่างหาก
* **สถิติและการวิเคราะห์ข้อสอบ (Psychometric Analytics):** คำนวณคะแนนเฉลี่ย, สูงสุด/ต่ำสุด, อัตราการสอบผ่าน, ค่าความเชื่อมั่นข้อสอบ **KR-20**, ค่าความยาก ($p$), อำนาจจำแนก ($D$) และแผนภูมิตัวลวง (Distractor Analysis รองรับ 6 ตัวเลือก **`A–F`**) พร้อมป้ายกำกับชุดข้อสอบและจำนวนผู้เข้าสอบ $N$ อย่างชัดเจน (สลับใช้ข้อมูล `NoID_Scans` ให้อัตโนมัติหากชุดนั้นยังไม่มีผลสแกนใน `Raw_Scans`)
* **Question Heatmap & Export CSV:** แสดงตารางความร้อนความแม่นยำรายข้อ, ปุ่มจัดการแบบมองเห็นชัดบนพื้นสว่าง (`.btn-outline-dark`) และส่งออกไฟล์ CSV (UTF-8 BOM เปิดภาษาไทยใน Excel ได้ทันที)

### 1.2 เครื่องมือออกแบบและสร้างกระดาษคำตอบ PDF (`template-generator.html`)
* **ฟอนต์ภาษาไทยคมชัดใน PDF:** ฝังชุดฟอนต์ **TH Sarabun** (`js/thai-font.js`) ลงใน `jsPDF` รองรับสระ วรรณยุกต์ และตัวเลือกภาษาไทย (`ก, ข, ค, ง, จ, ฉ`) ได้สมบูรณ์โดยไม่เพี้ยน
* **รูปแบบมาตรฐานครบถ้วน:**
  * 1–4 คอลัมน์ รองรับชุดมาตรฐาน (`20, 40, 60, 80, 100 ข้อ`) ทั้งตัวเลือกภาษาไทย (`ก-จ`) และภาษาอังกฤษ (`A-E`)
  * **กำหนดเองแบบอิสระ (Custom Layout):** ระบุจำนวนข้อ **1–120 ข้อ**, ตัวเลือก **3–6 ตัวเลือก**, คอลัมน์ **1–4 คอลัมน์**, และภาษา (`ไทย ก-ฉ / อังกฤษ A-F / ตัวเลข 1-6`) พร้อมคำนวณระยะลงหน้า A4 อัตโนมัติ
* **องค์ประกอบกระดาษคำตอบ A4 (100% Scale):**
  * มุมกระดาษ 4 จุด (`Top-Left 14x14 mm`, อื่นๆ `8x8 mm`)
  * แถบ Dual-Sided Timing Tracks (`ซ้าย 5.0x1.6 mm`, `ขวา 3.0x1.6 mm`)
  * กล่องรหัสนักเรียน 5 หลัก (0–9) พร้อมช่องเขียนตัวเลขด้านบน และกล่องกรอก **ชื่อ-สกุล, ชั้น, เลขที่, ห้อง, วันที่** พร้อมตัวอย่างการฝน
* **ส่งออกพิกัด JSON (`template_coords_*.json`):** ใช้ตรวจสอบ Schema และนำเข้าไปสแกนในแอปมือถือ **Pom Grade Scanner** ได้ทันที

---

## 2. โครงสร้างไฟล์
```text
web-console/
├── index.html                  # หน้าแดชบอร์ดหลัก (GIS Modal, KPIs, Room Details, Item Analysis, Heatmap)
├── template-generator.html     # หน้าออกแบบ PDF กระดาษคำตอบ A4 และ Export JSON
├── style.css                   # สไตล์ Light Theme + Responsive UI
├── favicon.png                 # Favicon โลโก้ Pom Grade (64x64)
├── assets/
│   └── icon.png                # ไอคอน Pom Grade สำหรับแถบหัวเว็บ (512x512)
├── js/
│   ├── app.js                  # ตรรกะแดชบอร์ด, Modal GIS, ตัวกรองและการเรนเดอร์ตาราง
│   ├── auth.js                 # Google Identity Services (GIS) OAuth 2.0 Client
│   ├── sheets-client.js        # Google Sheets API v4 Batch Fetcher
│   ├── analytics.js            # คำนวณ KR-20, ค่า p, ค่า D และตัวลวง
│   ├── config.js               # ค่าพิกัด Preset มาตรฐานและสูตร createCustomPreset (1–120 ข้อ)
│   ├── pdf-generator.js        # ตัวสร้าง PDF เวกเตอร์และ JSON Metadata
│   └── thai-font.js            # ฟอนต์ TH Sarabun (Base64) สำหรับ jsPDF
├── tests/
│   ├── test_pdf_generator.js   # ทดสอบพิกัด PDF, Presets, Custom Layout (13/13 Passed)
│   └── test_analytics.js       # ทดสอบ KR-20, Item Analysis และตัวลวง A-F (8/8 Passed)
└── README.md
```

---

## 3. การตั้งค่า Google Cloud Credentials & GitHub Pages
1. เปิดใช้งาน **Google Sheets API** ใน Google Cloud Console และสร้าง **OAuth client ID (Web application)**
2. เพิ่มโดเมนของเว็บในช่อง **Authorized JavaScript origins** (เช่น `https://suwansa-datraksa.github.io`)
3. ระบุ Client ID ผ่านปุ่ม **`การเชื่อมต่อ (GIS)`** บนแดชบอร์ด หรือตั้งค่าเริ่มต้นใน `js/app.js`
4. เข้าใช้งานเว็บออนไลน์บน GitHub Pages ได้ที่:
   * แดชบอร์ด: `https://suwansa-datraksa.github.io/Pom_Grade/web-console/index.html`
   * สร้างกระดาษคำตอบ: `https://suwansa-datraksa.github.io/Pom_Grade/web-console/template-generator.html`

---

## 4. ความปลอดภัย (Security Principles)
* **Zero Middle-Tier Storage:** ไม่มีการจัดเก็บ Token หรือผลสอบนักเรียนบนเซิร์ฟเวอร์อื่น ข้อมูลประมวลผลใน RAM ของเบราว์เซอร์เท่านั้น
* **Read-Only Scope:** ขอสิทธิ์เฉพาะ `https://www.googleapis.com/auth/spreadsheets.readonly` สำหรับหน้าแดชบอร์ด

---
**จัดทำโดย ครูสุวรรณษา เดชรักษา**
