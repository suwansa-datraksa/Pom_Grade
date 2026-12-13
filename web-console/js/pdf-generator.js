/**
 * PRODUCTION-GRADE HYBRID OMR EXAM SYSTEM — PDF GENERATOR ENGINE
 * Architecture Specification v6 (Phase 2)
 *
 * Responsibilities:
 *  - High-precision vector PDF generation via jsPDF at 100% scale (no margin clipping)
 *  - 4 asymmetric corner fiducial markers (Top-Left: 14x14 mm, Others: 8x8 mm)
 *  - Dual-sided timing tracks (Left: 5.0x1.6 mm, Right: 3.0x1.6 mm)
 *  - Standard 5-digit student ID matrix & configurable question choices (#666666 borders)
 *  - Export coordinate metadata JSON matching TemplateValidator.kt schema
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */

// Load embedded Thai font if available in window or module
let TH_FONT_DATA = (typeof TH_SARABUN_BASE64 !== 'undefined') ? TH_SARABUN_BASE64 : null;
if (!TH_FONT_DATA && typeof require !== 'undefined') {
  try {
    TH_FONT_DATA = require('./thai-font.js');
  } catch (e) {}
}

class OmrPdfGenerator {

  constructor(config = TEMPLATE_CONFIG) {
    this.config = config;
  }

  /**
   * Generates a complete OMR Sheet document and metadata.
   *
   * @param {Object} options
   * @param {string} options.examId e.g. "EXAM_001"
   * @param {string} options.examTitle e.g. "แบบทดสอบวิชาฟิสิกส์ กลางภาคเรียนที่ 2"
   * @param {string} options.presetKey e.g. "40_QUESTIONS_4_CHOICES"
   * @param {string} options.schoolName e.g. "โรงเรียนมาตรฐานวิทยาคาร"
   * @returns {{ doc: jsPDF, metadata: Object }}
   */
  generateSheet(options = {}) {
    const examId = options.examId || 'EXAM_001';
    const examTitle = options.examTitle || 'แบบทดสอบวัดผลการเรียนรู้มาตรฐาน';
    const presetKey = options.presetKey || '40_QUESTIONS_4_CHOICES';
    const schoolName = options.schoolName || 'โรงเรียนมาตรฐานวิทยาคาร';

    const preset = options.customConfig || this.config.PRESETS[presetKey] || this.config.PRESETS['40_QUESTIONS_4_CHOICES'];

    // Detect whether Thai preset or Thai text is requested
    const isThai = presetKey.endsWith('_TH') ||
      (options.customConfig && options.customConfig.choiceType === 'TH') ||
      (preset.choices && preset.choices[0] === 'ก') ||
      /[\u0E00-\u0E7F]/.test(examTitle) ||
      /[\u0E00-\u0E7F]/.test(schoolName);

    // Instantiate jsPDF: Unit in mm, Format A4 [210 x 297]
    const { jsPDF } = (typeof window !== 'undefined' && window.jspdf) ? window.jspdf : require('jspdf');
    const doc = new jsPDF({
      orientation: 'portrait',
      unit: 'mm',
      format: 'a4',
      compress: true
    });

    // Register Thai font in jsPDF if available
    let hasThaiFont = false;
    if (TH_FONT_DATA) {
      try {
        doc.addFileToVFS('THSarabun.ttf', TH_FONT_DATA);
        doc.addFont('THSarabun.ttf', 'THSarabun', 'normal');
        hasThaiFont = true;
      } catch (err) {
        console.warn('Could not register Thai font:', err);
      }
    }

    // Metadata payload for Android Scanner TemplateValidator.kt
    const metadata = {
      template_id: `tpl_${examId.toLowerCase()}_${presetKey.toLowerCase()}`,
      version: '6.0.0',
      exam_id: examId,
      exam_title: examTitle,
      created_at: new Date().toISOString(),
      credit: this.config.CREDIT,
      page_size: {
        width_mm: this.config.PAGE.WIDTH_MM,
        height_mm: this.config.PAGE.HEIGHT_MM
      },
      fiducials: {},
      timing_tracks: {
        left_bars: [],
        right_bars: []
      },
      student_id_matrix: {
        digits: this.config.STUDENT_ID.DIGITS,
        columns: []
      },
      questions: []
    };

    // 1. Draw Corner Fiducials
    this.drawFiducials(doc, metadata);

    // 2. Draw Header Banner & Metadata Labels
    this.drawHeader(doc, examId, examTitle, schoolName, isThai, hasThaiFont);

    // 3. Draw Student ID Grid
    this.drawStudentIdGrid(doc, metadata, isThai, hasThaiFont);

    // 4. Draw Student Info Handwriting Box (Name, Class, No, Room, Date)
    this.drawStudentInfoBox(doc, isThai, hasThaiFont);

    // 5. Draw Timing Tracks & Question Rows
    this.drawQuestionsAndTimingTracks(doc, metadata, preset, hasThaiFont);

    // 6. Draw Prominent Credit Footer
    this.drawFooter(doc, hasThaiFont);

    return { doc, metadata };
  }

  /**
   * 1. Corner Fiducials:
   * Top-Left: 14x14 mm (Orientation Anchor)
   * Top-Right: 8x8 mm
   * Bottom-Right: 8x8 mm
   * Bottom-Left: 8x8 mm
   */
  drawFiducials(doc, metadata) {
    const marginX = this.config.FIDUCIALS.MARGIN_X_MM;
    const marginY = this.config.FIDUCIALS.MARGIN_Y_MM;
    const pageWidth = this.config.PAGE.WIDTH_MM;
    const pageHeight = this.config.PAGE.HEIGHT_MM;

    doc.setFillColor(0, 0, 0); // Solid black

    // Top-Left (14 x 14 mm)
    const tlW = this.config.FIDUCIALS.TOP_LEFT.WIDTH_MM;
    const tlH = this.config.FIDUCIALS.TOP_LEFT.HEIGHT_MM;
    doc.rect(marginX, marginY, tlW, tlH, 'F');
    metadata.fiducials.top_left = {
      x_mm: marginX,
      y_mm: marginY,
      width_mm: tlW,
      height_mm: tlH,
      center_x_mm: marginX + (tlW / 2),
      center_y_mm: marginY + (tlH / 2)
    };

    // Top-Right (8 x 8 mm)
    const trW = this.config.FIDUCIALS.STANDARD.WIDTH_MM;
    const trH = this.config.FIDUCIALS.STANDARD.HEIGHT_MM;
    const trX = pageWidth - marginX - trW;
    const trY = marginY;
    doc.rect(trX, trY, trW, trH, 'F');
    metadata.fiducials.top_right = {
      x_mm: trX,
      y_mm: trY,
      width_mm: trW,
      height_mm: trH,
      center_x_mm: trX + (trW / 2),
      center_y_mm: trY + (trH / 2)
    };

    // Bottom-Right (8 x 8 mm)
    const brW = this.config.FIDUCIALS.STANDARD.WIDTH_MM;
    const brH = this.config.FIDUCIALS.STANDARD.HEIGHT_MM;
    const brX = pageWidth - marginX - brW;
    const brY = pageHeight - marginY - brH;
    doc.rect(brX, brY, brW, brH, 'F');
    metadata.fiducials.bottom_right = {
      x_mm: brX,
      y_mm: brY,
      width_mm: brW,
      height_mm: brH,
      center_x_mm: brX + (brW / 2),
      center_y_mm: brY + (brH / 2)
    };

    // Bottom-Left (8 x 8 mm)
    const blW = this.config.FIDUCIALS.STANDARD.WIDTH_MM;
    const blH = this.config.FIDUCIALS.STANDARD.HEIGHT_MM;
    const blX = marginX;
    const blY = pageHeight - marginY - blH;
    doc.rect(blX, blY, blW, blH, 'F');
    metadata.fiducials.bottom_left = {
      x_mm: blX,
      y_mm: blY,
      width_mm: blW,
      height_mm: blH,
      center_x_mm: blX + (blW / 2),
      center_y_mm: blY + (blH / 2)
    };
  }

  /**
   * 2. Header and exam instructions
   */
  drawHeader(doc, examId, examTitle, schoolName, isThai = true, hasThaiFont = false) {
    if (hasThaiFont) {
      doc.setFont('THSarabun', 'normal');
      doc.setFontSize(16);
    } else {
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(14);
    }
    doc.setTextColor(30, 58, 138); // Deep Navy
    doc.text(schoolName, 32.0, 18.0);

    if (hasThaiFont) {
      doc.setFontSize(13);
    } else {
      doc.setFontSize(10);
    }
    doc.setTextColor(15, 23, 42); // Slate 900
    doc.text(`Exam ID: ${examId} | ${examTitle}`, 32.0, 24.0);

    if (hasThaiFont) {
      doc.setFontSize(10);
    } else {
      doc.setFont('helvetica', 'normal');
      doc.setFontSize(8);
    }
    doc.setTextColor(100, 116, 139); // Slate 500
    const instr = isThai
      ? 'คำชี้แจง: ใช้ดินสอ 2B หรือปากกาดำ ฝนให้ดำเต็มวงกลม (ห้ามพับหรือทำให้กระดาษยับ)'
      : 'Instructions: Use 2B pencil or black pen to fill bubbles completely. Do not fold or smudge page.';
    doc.text(instr, 32.0, 29.0);

    // Decorative divider line
    doc.setDrawColor(203, 213, 225);
    doc.setLineWidth(0.3);
    doc.line(32.0, 32.0, 194.0, 32.0);
  }

  /**
   * 3. 5-Digit Student ID Bubble Matrix
   */
  drawStudentIdGrid(doc, metadata, isThai = true, hasThaiFont = false) {
    const startX = this.config.STUDENT_ID.START_X_MM;
    const startY = this.config.STUDENT_ID.START_Y_MM;
    const colSpacing = this.config.STUDENT_ID.COL_SPACING_MM;
    const rowSpacing = this.config.STUDENT_ID.ROW_SPACING_MM;
    const radius = this.config.STUDENT_ID.BUBBLE_RADIUS_MM;

    // Card frame around Student ID
    const cardX = 26.0;
    const cardY = 33.0;
    const cardW = 44.0;
    const cardH = 68.0;

    doc.setDrawColor(203, 213, 225); // #CBD5E1
    doc.setFillColor(248, 250, 252); // #F8FAFC
    doc.setLineWidth(0.3);
    doc.roundedRect(cardX, cardY, cardW, cardH, 2.0, 2.0, 'FD');

    // Header bar
    doc.setFillColor(241, 245, 249);
    doc.rect(cardX, cardY, cardW, 6.0, 'F');
    doc.line(cardX, cardY + 6.0, cardX + cardW, cardY + 6.0);

    // Header title
    if (hasThaiFont) {
      doc.setFont('THSarabun', 'normal');
      doc.setFontSize(10.5);
    } else {
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(8);
    }
    doc.setTextColor(30, 58, 138);
    const idTitle = isThai ? 'รหัสนักเรียน (STUDENT ID)' : 'STUDENT ID (5 Digits)';
    doc.text(idTitle, cardX + (cardW / 2), cardY + 4.5, { align: 'center' });

    // Instruction label
    if (hasThaiFont) {
      doc.setFontSize(8.5);
    } else {
      doc.setFont('helvetica', 'normal');
      doc.setFontSize(5.8);
    }
    doc.setTextColor(100, 116, 139);
    const idSub = isThai ? 'เขียนเลข 5 หลัก แล้วฝนวงกลมด้านล่าง' : 'Write Digits & Fill Below';
    doc.text(idSub, cardX + (cardW / 2), cardY + 8.8, { align: 'center' });

    doc.setDrawColor(102, 102, 102); // #666666 neutral gray
    doc.setLineWidth(this.config.BUBBLES.LINE_WIDTH_MM);

    for (let c = 0; c < this.config.STUDENT_ID.DIGITS; c++) {
      const colX = startX + (c * colSpacing);
      const colBubbles = [];

      // Column header box for student to write digit
      doc.setDrawColor(148, 163, 184);
      doc.setFillColor(255, 255, 255);
      doc.rect(colX - 2.8, startY + 1.5, 5.6, 5.5, 'FD');

      // Bubbles 0 to 9
      for (let digit = 0; digit <= 9; digit++) {
        const bubbleY = startY + 12.0 + (digit * rowSpacing);

        doc.setDrawColor(102, 102, 102);
        doc.setFillColor(255, 255, 255);
        doc.circle(colX, bubbleY, radius, 'FD');

        doc.setFont('helvetica', 'normal');
        doc.setFontSize(6.5);
        doc.setTextColor(85, 85, 85);
        doc.text(String(digit), colX, bubbleY + 0.9, { align: 'center' });

        colBubbles.push({
          digit: digit,
          x_mm: colX,
          y_mm: bubbleY,
          radius_mm: radius
        });
      }

      metadata.student_id_matrix.columns.push(colBubbles);
    }
  }

  /**
   * 3.1 Student Information & Handwriting Box (ชื่อ-สกุล, ชั้น, เลขที่, ห้อง, วันที่)
   */
  drawStudentInfoBox(doc, isThai = true, hasThaiFont = false) {
    const boxX = 72.0;
    const boxY = 33.0;
    const boxW = 122.0;
    const boxH = 68.0;

    // Outer card
    doc.setDrawColor(203, 213, 225); // #CBD5E1
    doc.setFillColor(248, 250, 252); // #F8FAFC
    doc.setLineWidth(0.3);
    doc.roundedRect(boxX, boxY, boxW, boxH, 2.0, 2.0, 'FD');

    // Header bar
    doc.setFillColor(241, 245, 249); // #F1F5F9
    doc.rect(boxX, boxY, boxW, 6.0, 'F');
    doc.line(boxX, boxY + 6.0, boxX + boxW, boxY + 6.0);

    // Header title
    if (hasThaiFont) {
      doc.setFont('THSarabun', 'normal');
      doc.setFontSize(11);
    } else {
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(8.5);
    }
    doc.setTextColor(30, 58, 138); // Deep Navy #1E3A8A
    const infoTitle = isThai ? 'ข้อมูลผู้เข้าสอบ (STUDENT INFORMATION)' : 'STUDENT INFORMATION';
    doc.text(infoTitle, boxX + 4.0, boxY + 4.5);

    // Field font
    if (hasThaiFont) {
      doc.setFont('THSarabun', 'normal');
      doc.setFontSize(10.5);
    } else {
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(8);
    }
    doc.setTextColor(15, 23, 42); // Slate 900

    // Field 1: Name - Surname
    const fName = isThai ? 'ชื่อ - สกุล (Name):' : 'Name - Surname:';
    doc.text(fName, boxX + 4.0, boxY + 13.5);
    doc.setDrawColor(148, 163, 184); // Slate 400
    doc.setLineWidth(0.25);
    const line1Start = boxX + (isThai ? 26.0 : 31.0);
    doc.line(line1Start, boxY + 14.5, boxX + boxW - 4.0, boxY + 14.5);

    // Field 2: Class & Seat No.
    const fClass = isThai ? 'ชั้น (Grade):' : 'Class / Grade:';
    doc.text(fClass, boxX + 4.0, boxY + 22.0);
    const lineClassStart = boxX + (isThai ? 20.0 : 25.0);
    doc.line(lineClassStart, boxY + 23.0, boxX + 56.0, boxY + 23.0);

    const fSeat = isThai ? 'เลขที่ (No.):' : 'Seat / No.:';
    doc.text(fSeat, boxX + 62.0, boxY + 22.0);
    const lineSeatStart = boxX + (isThai ? 76.0 : 78.0);
    doc.line(lineSeatStart, boxY + 23.0, boxX + boxW - 4.0, boxY + 23.0);

    // Field 3: Room & Date
    const fRoom = isThai ? 'ห้อง (Room):' : 'Room:';
    doc.text(fRoom, boxX + 4.0, boxY + 30.5);
    const lineRoomStart = boxX + (isThai ? 22.0 : 16.0);
    doc.line(lineRoomStart, boxY + 31.5, boxX + 56.0, boxY + 31.5);

    const fDate = isThai ? 'วันที่ (Date):' : 'Date:';
    doc.text(fDate, boxX + 62.0, boxY + 30.5);
    const lineDateStart = boxX + (isThai ? 76.0 : 72.0);
    doc.line(lineDateStart, boxY + 31.5, boxX + boxW - 4.0, boxY + 31.5);

    // Divider line before instructions
    doc.setDrawColor(203, 213, 225);
    doc.line(boxX, boxY + 37.0, boxX + boxW, boxY + 37.0);

    // Instructions
    if (hasThaiFont) {
      doc.setFont('THSarabun', 'normal');
      doc.setFontSize(9.5);
    } else {
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(7.2);
    }
    doc.setTextColor(100, 116, 139); // Slate 500
    const instrBox = isThai
      ? 'คำชี้แจง: ใช้ดินสอ 2B หรือปากกาดำ ฝนให้ดำเต็มวงกลม (ห้ามพับหรือทำให้กระดาษยับ)'
      : 'INSTRUCTIONS: Fill bubbles completely with 2B pencil (Do not fold/smudge)';
    doc.text(instrBox, boxX + 4.0, boxY + 43.0);

    // Guide Bubbles
    const guideY = boxY + 53.0;
    const r = 2.0;

    // Example 1: Correct [OK]
    doc.setFillColor(0, 0, 0);
    doc.circle(boxX + 10.0, guideY, r, 'F');
    if (hasThaiFont) {
      doc.setFont('THSarabun', 'normal');
      doc.setFontSize(9.5);
    } else {
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(7);
    }
    doc.setTextColor(22, 101, 52); // Emerald 800
    doc.text(isThai ? 'ถูกต้อง (OK)' : 'Correct', boxX + 14.0, guideY + 0.8);

    // Example 2: Incorrect (X)
    doc.setDrawColor(102, 102, 102);
    doc.setFillColor(255, 255, 255);
    doc.circle(boxX + 40.0, guideY, r, 'FD');
    doc.setDrawColor(220, 38, 38);
    doc.setLineWidth(0.3);
    doc.line(boxX + 38.5, guideY - 1.5, boxX + 41.5, guideY + 1.5);
    doc.line(boxX + 38.5, guideY + 1.5, boxX + 41.5, guideY - 1.5);
    doc.setTextColor(153, 27, 27); // Red 800
    doc.text(isThai ? 'ผิด' : 'Incorrect', boxX + 44.0, guideY + 0.8);

    // Example 3: Incorrect (Slash)
    doc.setDrawColor(102, 102, 102);
    doc.setFillColor(255, 255, 255);
    doc.circle(boxX + 70.0, guideY, r, 'FD');
    doc.setDrawColor(220, 38, 38);
    doc.line(boxX + 68.5, guideY + 1.5, boxX + 71.5, guideY - 1.5);
    doc.text(isThai ? 'ผิด' : 'Incorrect', boxX + 74.0, guideY + 0.8);

    // Example 4: Incorrect (Small dot)
    doc.setDrawColor(102, 102, 102);
    doc.setFillColor(255, 255, 255);
    doc.circle(boxX + 100.0, guideY, r, 'FD');
    doc.setFillColor(220, 38, 38);
    doc.circle(boxX + 100.0, guideY, 0.7, 'F');
    doc.text(isThai ? 'ผิด' : 'Incorrect', boxX + 104.0, guideY + 0.8);
  }

  /**
   * Helper to draw choice labels (supports Thai vector glyphs ก-ฉ and standard alphanumeric)
   */
  drawChoiceLabel(doc, label, cx, cy, radius, hasThaiFont = false) {
    if (hasThaiFont) {
      doc.setFont('THSarabun', 'normal');
      doc.setFontSize(radius < 2.0 ? 8.5 : 10.5);
      doc.setTextColor(85, 85, 85);
      doc.text(String(label), cx, cy + (radius < 2.0 ? 0.75 : 0.95), { align: 'center' });
      return;
    }
    if (label === 'ก') {
      doc.setDrawColor(85, 85, 85);
      doc.setLineWidth(0.25);
      // Left vertical stem
      doc.line(cx - 0.7, cy + 0.9, cx - 0.7, cy - 0.3);
      // Beak (left indent)
      doc.line(cx - 0.7, cy - 0.3, cx - 0.35, cy - 0.45);
      doc.line(cx - 0.35, cy - 0.45, cx - 0.1, cy - 0.85);
      // Top arch
      doc.line(cx - 0.1, cy - 0.85, cx + 0.6, cy - 0.85);
      // Right stem
      doc.line(cx + 0.6, cy - 0.85, cx + 0.6, cy + 0.9);
    } else if (label === 'ข') {
      doc.setDrawColor(85, 85, 85);
      doc.setLineWidth(0.25);
      doc.circle(cx - 0.35, cy - 0.6, 0.25, 'S');
      doc.line(cx - 0.35, cy - 0.35, cx - 0.35, cy + 0.9);
      doc.line(cx - 0.35, cy + 0.9, cx + 0.6, cy + 0.9);
      doc.line(cx + 0.6, cy + 0.9, cx + 0.6, cy - 0.8);
    } else if (label === 'ค') {
      doc.setDrawColor(85, 85, 85);
      doc.setLineWidth(0.25);
      doc.circle(cx - 0.35, cy - 0.2, 0.25, 'S');
      doc.line(cx - 0.6, cy - 0.2, cx - 0.6, cy + 0.9);
      doc.line(cx - 0.35, cy - 0.45, cx + 0.1, cy - 0.85);
      doc.line(cx + 0.1, cy - 0.85, cx + 0.6, cy - 0.85);
      doc.line(cx + 0.6, cy - 0.85, cx + 0.6, cy + 0.9);
    } else if (label === 'ง') {
      doc.setDrawColor(85, 85, 85);
      doc.setLineWidth(0.25);
      doc.circle(cx + 0.3, cy - 0.6, 0.25, 'S');
      doc.line(cx + 0.3, cy - 0.35, cx + 0.3, cy + 0.9);
      doc.line(cx + 0.3, cy + 0.9, cx - 0.6, cy + 0.2);
    } else if (label === 'จ') {
      doc.setDrawColor(85, 85, 85);
      doc.setLineWidth(0.25);
      doc.line(cx + 0.4, cy - 0.85, cx - 0.5, cy + 0.1);
      doc.line(cx - 0.5, cy + 0.1, cx - 0.5, cy + 0.6);
      doc.line(cx - 0.5, cy + 0.6, cx + 0.4, cy + 0.6);
      doc.line(cx + 0.4, cy + 0.6, cx + 0.4, cy + 0.1);
      doc.line(cx + 0.4, cy + 0.1, cx - 0.1, cy + 0.1);
    } else if (label === 'ฉ') {
      doc.setDrawColor(85, 85, 85);
      doc.setLineWidth(0.25);
      doc.circle(cx - 0.35, cy - 0.5, 0.25, 'S');
      doc.line(cx - 0.35, cy - 0.25, cx - 0.35, cy + 0.9);
      doc.line(cx - 0.35, cy + 0.9, cx + 0.5, cy + 0.9);
      doc.line(cx + 0.5, cy + 0.9, cx + 0.5, cy - 0.7);
      doc.line(cx + 0.5, cy - 0.7, cx - 0.1, cy - 0.7);
    } else {
      doc.setFont('helvetica', 'normal');
      doc.setFontSize(radius < 2.0 ? 5.5 : 6.5);
      doc.setTextColor(85, 85, 85);
      doc.text(String(label), cx, cy + (radius < 2.0 ? 0.7 : 0.9), { align: 'center' });
    }
  }

  /**
   * 4. Dual-Sided Timing Tracks & Question Rows
   * Left Bar: 5.0 x 1.6 mm
   * Right Bar: 3.0 x 1.6 mm
   * Positioned precisely at row mid-line
   */
  drawQuestionsAndTimingTracks(doc, metadata, preset, hasThaiFont = false) {
    const numQuestions = preset.questions;
    const choices = preset.choices;
    const numCols = preset.columns;
    const rowsPerCol = Math.ceil(numQuestions / numCols);
    const startY = preset.startY || 104.0;
    const rowHeight = preset.rowHeight || 7.8;
    const choiceSpacing = preset.choiceSpacing || 8.0;
    const bubbleRadius = (rowHeight < 6.0 || numCols >= 4) ? 1.9 : this.config.BUBBLES.RADIUS_MM;
    const firstBubbleOffset = numCols >= 4 ? 6.5 : (rowHeight < 6.0 ? 7.5 : 9.0);

    const leftBarX = this.config.TIMING_TRACKS.MARGIN_LEFT_X_MM;
    const rightBarX = this.config.TIMING_TRACKS.MARGIN_RIGHT_X_MM;
    const leftBarW = this.config.TIMING_TRACKS.LEFT_BAR.WIDTH_MM;
    const leftBarH = this.config.TIMING_TRACKS.LEFT_BAR.HEIGHT_MM;
    const rightBarW = this.config.TIMING_TRACKS.RIGHT_BAR.WIDTH_MM;
    const rightBarH = this.config.TIMING_TRACKS.RIGHT_BAR.HEIGHT_MM;

    doc.setFillColor(0, 0, 0); // Solid black timing tracks

    // Draw timing bars for each row
    for (let r = 0; r < rowsPerCol; r++) {
      const rowCenterY = startY + (r * rowHeight);
      const barTopLeftY = rowCenterY - (leftBarH / 2);
      const barTopRightY = rowCenterY - (rightBarH / 2);

      // Left bar (5.0 x 1.6 mm)
      doc.rect(leftBarX, barTopLeftY, leftBarW, leftBarH, 'F');
      metadata.timing_tracks.left_bars.push({
        row_index: r,
        x_mm: leftBarX,
        y_mm: barTopLeftY,
        width_mm: leftBarW,
        height_mm: leftBarH,
        center_x_mm: leftBarX + (leftBarW / 2),
        center_y_mm: rowCenterY
      });

      // Right bar (3.0 x 1.6 mm)
      doc.rect(rightBarX, barTopRightY, rightBarW, rightBarH, 'F');
      metadata.timing_tracks.right_bars.push({
        row_index: r,
        x_mm: rightBarX,
        y_mm: barTopRightY,
        width_mm: rightBarW,
        height_mm: rightBarH,
        center_x_mm: rightBarX + (rightBarW / 2),
        center_y_mm: rowCenterY
      });
    }

    // Dynamic column start positions based on numCols (1, 2, 3, or 4 columns)
    let colStarts = [];
    if (numCols === 1) {
      colStarts = [28.0];
    } else if (numCols === 2) {
      colStarts = [26.0, 114.0];
    } else if (numCols === 3) {
      colStarts = [23.0, 81.0, 139.0];
    } else if (numCols === 4) {
      colStarts = [24.0, 66.0, 108.0, 150.0];
    } else {
      const step = 168.0 / numCols;
      colStarts = Array.from({ length: numCols }, (_, i) => parseFloat((22.0 + i * step).toFixed(1)));
    }

    // Draw Questions
    for (let q = 1; q <= numQuestions; q++) {
      const colIdx = Math.floor((q - 1) / rowsPerCol);
      const rowInCol = (q - 1) % rowsPerCol;
      const rowCenterY = startY + (rowInCol * rowHeight);
      const colStartX = colStarts[colIdx] || 26.0;

      // Question Number Label
      doc.setFont('helvetica', 'bold');
      doc.setFontSize(numCols >= 4 ? 6.0 : (rowHeight < 6.0 ? 6.5 : 8));
      doc.setTextColor(30, 58, 138);
      if (numCols >= 4) {
        doc.text(String(q), colStartX + firstBubbleOffset - 3.2, rowCenterY + 0.8, { align: 'right' });
      } else {
        doc.text(String(q).padStart(2, ' '), colStartX, rowCenterY + 1.0);
      }

      const qOptions = [];
      const leftP = metadata.timing_tracks.left_bars[rowInCol];
      const rightP = metadata.timing_tracks.right_bars[rowInCol];

      // Choice Bubbles
      for (let cIdx = 0; cIdx < choices.length; cIdx++) {
        const choiceLabel = choices[cIdx];
        const bubbleX = colStartX + firstBubbleOffset + (cIdx * choiceSpacing);

        doc.setDrawColor(102, 102, 102); // #666666
        doc.setFillColor(255, 255, 255);
        doc.setLineWidth(this.config.BUBBLES.LINE_WIDTH_MM);
        doc.circle(bubbleX, rowCenterY, bubbleRadius, 'FD');

        // Draw Choice Label (Supports Thai ก-ฉ and Alphanumeric A-F)
        this.drawChoiceLabel(doc, choiceLabel, bubbleX, rowCenterY, bubbleRadius, hasThaiFont);

        // Calculate normalized t-offset between Left Track and Right Track
        const tOffset = (bubbleX - leftP.center_x_mm) / (rightP.center_x_mm - leftP.center_x_mm);

        qOptions.push({
          choice: choiceLabel,
          x_mm: bubbleX,
          y_mm: rowCenterY,
          radius_mm: bubbleRadius,
          t_offset: parseFloat(tOffset.toFixed(4))
        });
      }

      metadata.questions.push({
        question_number: q,
        row_index: rowInCol,
        column_index: colIdx,
        options: qOptions
      });
    }
  }

  /**
   * 5. Prominent Credit Footer
   */
  drawFooter(doc, hasThaiFont = false) {
    if (hasThaiFont) {
      doc.setFont('THSarabun', 'normal');
      doc.setFontSize(10.5);
    } else {
      doc.setFont('helvetica', 'italic');
      doc.setFontSize(8);
    }
    doc.setTextColor(100, 116, 139);
    doc.text(this.config.CREDIT, 105.0, 289.0, { align: 'center' });
  }

  /**
   * Validates metadata according to acceptance criteria.
   *
   * @param {Object} metadata
   * @returns {{ valid: boolean, errors: string[] }}
   */
  static validateMetadata(metadata) {
    const errors = [];

    if (!metadata || !metadata.fiducials) {
      errors.push('Missing fiducials in metadata');
      return { valid: false, errors };
    }

    const { top_left, top_right, bottom_right, bottom_left } = metadata.fiducials;

    // Acceptance Criteria: Top-left precisely 14x14 mm, others 8x8 mm
    if (!top_left || top_left.width_mm !== 14.0 || top_left.height_mm !== 14.0) {
      errors.push(`Top-left fiducial must be precisely 14x14 mm (got ${top_left?.width_mm}x${top_left?.height_mm})`);
    }

    [top_right, bottom_right, bottom_left].forEach((f, idx) => {
      const name = ['top_right', 'bottom_right', 'bottom_left'][idx];
      if (!f || f.width_mm !== 8.0 || f.height_mm !== 8.0) {
        errors.push(`${name} fiducial must be precisely 8x8 mm (got ${f?.width_mm}x${f?.height_mm})`);
      }
    });

    // Timing tracks validation
    const { left_bars, right_bars } = metadata.timing_tracks || {};
    if (!Array.isArray(left_bars) || left_bars.length === 0) {
      errors.push('Missing left timing tracks');
    } else {
      const invalidLeft = left_bars.find(b => b.width_mm !== 5.0 || b.height_mm !== 1.6);
      if (invalidLeft) {
        errors.push(`Left timing bar must be 5.0x1.6 mm (found row ${invalidLeft.row_index})`);
      }
    }

    if (!Array.isArray(right_bars) || right_bars.length === 0) {
      errors.push('Missing right timing tracks');
    } else {
      const invalidRight = right_bars.find(b => b.width_mm !== 3.0 || b.height_mm !== 1.6);
      if (invalidRight) {
        errors.push(`Right timing bar must be 3.0x1.6 mm (found row ${invalidRight.row_index})`);
      }
    }

    // Questions validation
    if (!Array.isArray(metadata.questions) || metadata.questions.length === 0) {
      errors.push('No questions defined in metadata');
    }

    return {
      valid: errors.length === 0,
      errors
    };
  }
}

// Export for Node.js testing and Browser window
if (typeof module !== 'undefined' && module.exports) {
  module.exports = OmrPdfGenerator;
}

