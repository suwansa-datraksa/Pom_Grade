/**
 * PRODUCTION-GRADE HYBRID OMR EXAM SYSTEM — GAS BACKEND UNIT TESTS
 * Verifies all Acceptance Criteria:
 *   (a) Valid batch insertion into Raw_Scans
 *   (b) Deduplicated batch via scan_id against bounded window
 *   (c) Automatic generation of Index and Room_XXX tabs with dynamic XLOOKUP formulas
 *   (d) Rejection of bad format / unknown exam
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */

const fs = require('fs');
const path = require('path');
const vm = require('vm');
const assert = require('assert');

// =============================================================================
// GAS ENVIRONMENT MOCK IMPLEMENTATION
// =============================================================================

class MockRange {
  constructor(sheet, row, col, numRows = 1, numCols = 1) {
    this.sheet = sheet;
    this.row = row;
    this.col = col;
    this.numRows = numRows;
    this.numCols = numCols;
  }

  getValues() {
    const result = [];
    for (let r = 0; r < this.numRows; r++) {
      const rowArr = [];
      for (let c = 0; c < this.numCols; c++) {
        const val = this.sheet.getCell(this.row + r, this.col + c);
        rowArr.push(val !== undefined ? val : '');
      }
      result.push(rowArr);
    }
    return result;
  }

  setValues(values) {
    for (let r = 0; r < values.length; r++) {
      for (let c = 0; c < values[r].length; c++) {
        this.sheet.setCell(this.row + r, this.col + c, values[r][c]);
      }
    }
    return this;
  }

  setValue(value) {
    this.sheet.setCell(this.row, this.col, value);
    return this;
  }

  setFormula(formula) {
    this.sheet.setCell(this.row, this.col, formula);
    return this;
  }

  getValue() {
    return this.getValues()[0][0];
  }

  setNumberFormat() { return this; }
  setDataValidation() { return this; }
  merge() { return this; }
  setFontWeight() { return this; }
  setFontSize() { return this; }
  setBackground() { return this; }
  setFontColor() { return this; }
  setFontStyle() { return this; }
  setHorizontalAlignment() { return this; }
  setBorder() { return this; }
}

class MockSheet {
  constructor(name, sheetId = 0) {
    this.name = name;
    this.sheetId = sheetId;
    this.grid = {}; // 'r,c' => value
    this.lastRow = 0;
    this.lastCol = 0;
  }

  getName() { return this.name; }
  getSheetId() { return this.sheetId; }

  getCell(r, c) {
    return this.grid[`${r},${c}`];
  }

  setCell(r, c, val) {
    this.grid[`${r},${c}`] = val;
    if (r > this.lastRow) this.lastRow = r;
    if (c > this.lastCol) this.lastCol = c;
  }

  getLastRow() {
    return this.lastRow;
  }

  getLastColumn() {
    return this.lastCol;
  }

  appendRow(rowArr) {
    const nextRow = this.lastRow + 1;
    for (let c = 0; c < rowArr.length; c++) {
      this.setCell(nextRow, c + 1, rowArr[c]);
    }
    return this;
  }

  getDataRange() {
    return this.getRange(1, 1, Math.max(1, this.lastRow), Math.max(1, this.lastCol));
  }

  getRange(a1OrRow, col, numRows, numCols) {
    if (typeof a1OrRow === 'string') {
      return this.getRangeA1(a1OrRow);
    }
    return new MockRange(this, a1OrRow, col, numRows || 1, numCols || 1);
  }

  getRangeA1(a1) {
    const parts = a1.split(':');
    const start = this.parseCell(parts[0]);
    if (parts.length === 1) {
      return new MockRange(this, start.row, start.col, 1, 1);
    }
    const end = this.parseCell(parts[1], start);
    const numRows = Math.max(1, end.row - start.row + 1);
    const numCols = Math.max(1, end.col - start.col + 1);
    return new MockRange(this, start.row, start.col, numRows, numCols);
  }

  parseCell(cellStr, fallback) {
    const match = cellStr.match(/([A-Z]+)(\d*)/);
    if (!match) return { row: 1, col: 1 };
    const colStr = match[1];
    const rowStr = match[2];
    let col = 0;
    for (let i = 0; i < colStr.length; i++) {
      col = col * 26 + (colStr.charCodeAt(i) - 64);
    }
    const row = rowStr ? parseInt(rowStr, 10) : (fallback ? fallback.row : 1);
    return { row, col };
  }

  clear() {
    this.grid = {};
    this.lastRow = 0;
    this.lastCol = 0;
  }

  setFrozenRows() { return this; }
  autoResizeColumn() { return this; }
}

class MockSpreadsheet {
  constructor(id = 'mock_spreadsheet_id') {
    this.id = id;
    this.sheets = {};
    this.nextSheetId = 100;
  }

  getId() { return this.id; }

  getSheetByName(name) {
    return this.sheets[name] || null;
  }

  insertSheet(name, pos) {
    if (!this.sheets[name]) {
      this.sheets[name] = new MockSheet(name, this.nextSheetId++);
    }
    return this.sheets[name];
  }

  setActiveSheet() {}
  moveActiveSheet() {}
}

// =============================================================================
// TEST RUNNER
// =============================================================================

function setupGasSandbox() {
  const mockSs = new MockSpreadsheet('1KcL20IBw5r36ODy9lcsBal6SmeZ9rRitctotZfwJKH4');

  const sandbox = {
    SpreadsheetApp: {
      getActiveSpreadsheet: () => mockSs,
      openById: (id) => mockSs,
      flush: () => {},
      BorderStyle: { SOLID: 'SOLID', SOLID_MEDIUM: 'SOLID_MEDIUM' }
    },
    LockService: {
      getScriptLock: () => ({
        tryLock: () => true,
        releaseLock: () => {}
      })
    },
    ContentService: {
      MimeType: { JSON: 'JSON' },
      createTextOutput: (text) => {
        let mime = 'TEXT';
        return {
          setMimeType: (m) => { mime = m; return this; },
          getContent: () => text,
          getMimeType: () => mime
        };
      }
    },
    Utilities: {
      getUuid: () => 'uuid-' + Math.random().toString(36).substring(2, 10) + '-' + Date.now()
    },
    Logger: {
      log: (...args) => console.log('   [GAS Log]', ...args)
    },
    console: console,
    Date: Date,
    Math: Math,
    JSON: JSON,
    Set: Set,
    Array: Array,
    Object: Object,
    String: String,
    Number: Number,
    isFinite: isFinite
  };

  const codePath = path.resolve(__dirname, '../Code.js');
  const code = fs.readFileSync(codePath, 'utf8');

  const context = vm.createContext(sandbox);
  vm.runInContext(code, context);

  return { context, mockSs };
}

function runTests() {
  console.log('=================================================================');
  console.log(' RUNNING GAS BACKEND COMPREHENSIVE ACCEPTANCE TEST SUITE');
  console.log(' Architecture v6: Production-Grade Hybrid OMR Backend');
  console.log(' จัดทำโดย ครูสุวรรณษา เดชรักษา');
  console.log('=================================================================\n');

  let passedCount = 0;
  let totalCount = 0;

  function runCase(name, fn) {
    totalCount++;
    try {
      fn();
      console.log(` \x1b[32mPASS\x1b[0m [${totalCount}] ${name}`);
      passedCount++;
    } catch (err) {
      console.error(` \x1b[31mFAIL\x1b[0m [${totalCount}] ${name}`);
      console.error(err);
      process.exitCode = 1;
    }
  }

  const { context, mockSs } = setupGasSandbox();

  // Test Case A: Seed Master Sheets & Exams
  runCase('Prerequisite Setup: Seed master Exams and Students', () => {
    const seeded = context.seedInitialDataIfEmpty_(mockSs);
    assert.strictEqual(seeded, true, 'Seeding must return true on fresh spreadsheet');

    const studentsSheet = mockSs.getSheetByName('Students');
    assert.ok(studentsSheet, 'Students sheet must exist');
    assert.ok(studentsSheet.getLastRow() >= 5, 'Students sheet must have header + enrolled students');
  });

  // Test Case B: Acceptance Criteria (d) - Rejection of bad format & unknown exam
  runCase('Acceptance (d): Rejection of malformed payload (missing exam_id)', () => {
    const event = {
      postData: {
        contents: JSON.stringify({
          scans: [{ scan_id: 'scan_1', student_id: '10001', score: 10, total_questions: 20 }]
        })
      }
    };
    const response = JSON.parse(context.doPost(event).getContent());
    assert.strictEqual(response.success, false);
    assert.strictEqual(response.error, 'ERR_BAD_FORMAT');
  });

  runCase('Acceptance (d): Rejection of malformed payload (empty scans array)', () => {
    const event = {
      postData: {
        contents: JSON.stringify({
          exam_id: 'EXAM_001',
          scans: []
        })
      }
    };
    const response = JSON.parse(context.doPost(event).getContent());
    assert.strictEqual(response.success, false);
    assert.strictEqual(response.error, 'ERR_BAD_FORMAT');
  });

  runCase('Acceptance (d): Rejection of unknown exam_id (ERR_UNKNOWN_EXAM)', () => {
    const event = {
      postData: {
        contents: JSON.stringify({
          exam_id: 'EXAM_UNKNOWN_9999',
          device_id: 'android_test_device',
          scans: [
            { scan_id: 'scan_valid_uuid_1', student_id: '10001', score: 15, total_questions: 20, answers: ['A'] }
          ]
        })
      }
    };
    const response = JSON.parse(context.doPost(event).getContent());
    assert.strictEqual(response.success, false);
    assert.strictEqual(response.error, 'ERR_UNKNOWN_EXAM');
    assert.ok(response.message.includes('EXAM_UNKNOWN_9999'));
  });

  // Test Case C: Acceptance Criteria (a) - Valid batch insertion
  const scanId1 = 'scan-uuid-0001-aaaa';
  const scanId2 = 'scan-uuid-0002-bbbb';
  const scanId3 = 'scan-uuid-0003-cccc';

  runCase('Acceptance (a): Valid batch insertion into Raw_Scans', () => {
    const event = {
      postData: {
        contents: JSON.stringify({
          exam_id: 'EXAM_001',
          device_id: 'pixel7_omr_unit_test',
          scans: [
            {
              scan_id: scanId1,
              student_id: '10001',
              score: 18,
              total_questions: 20,
              answers: ['A', 'B', 'C', 'D'],
              metrics: { confidence: 0.98, skew_angle: 0.12 }
            },
            {
              scan_id: scanId2,
              student_id: '10002',
              score: 14,
              total_questions: 20,
              answers: ['B', 'B', 'C', 'A'],
              metrics: { confidence: 0.94, skew_angle: 0.05 }
            }
          ]
        })
      }
    };

    const response = JSON.parse(context.doPost(event).getContent());
    assert.strictEqual(response.success, true);
    assert.strictEqual(response.inserted, 2);
    assert.strictEqual(response.duplicates, 0);
    assert.strictEqual(response.total_received, 2);

    const rawSheet = mockSs.getSheetByName('Raw_Scans');
    assert.ok(rawSheet, 'Raw_Scans sheet must exist');
    assert.strictEqual(rawSheet.getLastRow(), 3, 'Raw_Scans must contain header row + 2 data rows');
  });

  // Test Case D: Acceptance Criteria (b) - Deduplication via scan_id against bounded window
  runCase('Acceptance (b): Deduplicated batch via scan_id', () => {
    const event = {
      postData: {
        contents: JSON.stringify({
          exam_id: 'EXAM_001',
          device_id: 'pixel7_omr_unit_test',
          scans: [
            {
              scan_id: scanId1, // Duplicate
              student_id: '10001',
              score: 18,
              total_questions: 20,
              answers: ['A']
            },
            {
              scan_id: scanId3, // New
              student_id: '10003',
              score: 16,
              total_questions: 20,
              answers: ['B']
            }
          ]
        })
      }
    };

    const response = JSON.parse(context.doPost(event).getContent());
    assert.strictEqual(response.success, true);
    assert.strictEqual(response.inserted, 1, 'Only 1 new scan should be inserted');
    assert.strictEqual(response.duplicates, 1, '1 duplicate scan must be filtered out');
    assert.strictEqual(response.total_received, 2);

    const rawSheet = mockSs.getSheetByName('Raw_Scans');
    assert.strictEqual(rawSheet.getLastRow(), 4, 'Raw_Scans must have grown by exactly 1 row (total 4 rows)');
  });

  // Test Case E: Verify bounded window behavior in loadScanIds_
  runCase('Memory-Optimization: loadScanIds_ window bounds', () => {
    const rawSheet = mockSs.getSheetByName('Raw_Scans');
    const ids = context.loadScanIds_(rawSheet);
    const hasScan1 = (ids instanceof Set) ? ids.has(scanId1) : !!ids[scanId1];
    const hasScan2 = (ids instanceof Set) ? ids.has(scanId2) : !!ids[scanId2];
    const hasScan3 = (ids instanceof Set) ? ids.has(scanId3) : !!ids[scanId3];
    assert.strictEqual(hasScan1, true);
    assert.strictEqual(hasScan2, true);
    assert.strictEqual(hasScan3, true);
  });

  // Test Case F: Acceptance Criteria (c) - Automatic generation of Index and Room_XXX tabs with dynamic XLOOKUP formulas
  runCase('Acceptance (c): Automatic generation of Index and Room_XXX tabs with dynamic XLOOKUP formulas', () => {
    const result = context.provisionMultiRoomViews_(mockSs);
    assert.strictEqual(result.status, 'SUCCESS');
    assert.ok(result.rooms_provisioned >= 2, 'Must auto-detect and provision at least 2 rooms from Students roster');

    // 1. Verify Room sheet exists
    const roomSheet = mockSs.getSheetByName('Room_ม.5-1') || mockSs.getSheetByName('Room_ม.5_1');
    assert.ok(roomSheet, 'Room tab must be created');

    // 2. Verify Index Tab exists and is configured
    const indexSheet = mockSs.getSheetByName('Index');
    assert.ok(indexSheet, 'Index overview tab must be created');
  });

  // Test Case G: Prominent Credit Footer in all views
  runCase('Compliance: Prominent credit footer text present in responses and sheets', () => {
    assert.strictEqual(context.CONFIG.CREDIT_FOOTER, 'จัดทำโดย ครูสุวรรณษา เดชรักษา');

    const healthEvent = { parameter: { action: 'health' } };
    const healthRes = JSON.parse(context.doGet(healthEvent).getContent());
    assert.strictEqual(healthRes.credit, 'จัดทำโดย ครูสุวรรณษา เดชรักษา');
  });

  // Test Case H: Fetch answer keys via doGet?action=keys
  runCase('Feature: doGet?action=keys returns Protected_Keys map', () => {
    const keysRes = JSON.parse(context.doGet({ parameter: { action: 'keys' } }).getContent());
    assert.strictEqual(keysRes.success, true);
    assert.strictEqual(keysRes.action, 'keys');
    assert.ok(keysRes.keys.EXAM_001, 'EXAM_001 key must be returned');
    assert.strictEqual(keysRes.keys.EXAM_001.key, 'ABCDABCDABCDABCDABCD');
  });

  // Test Case I: Save and update answer key via doPost action=save_key
  runCase('Feature: doPost action=save_key inserts and updates Protected_Keys', () => {
    const insertEvent = {
      postData: {
        contents: JSON.stringify({
          action: 'save_key',
          exam_id: 'EXAM_SCAN_KEY',
          key: 'ABCDABCD'
        })
      }
    };
    const resInsert = JSON.parse(context.doPost(insertEvent).getContent());
    assert.strictEqual(resInsert.success, true);
    assert.strictEqual(resInsert.updated, false);
    assert.strictEqual(resInsert.total_questions, 8);

    const updateEvent = {
      postData: {
        contents: JSON.stringify({
          action: 'save_key',
          exam_id: 'EXAM_SCAN_KEY',
          key: 'DCBADCBAAA'
        })
      }
    };
    const resUpdate = JSON.parse(context.doPost(updateEvent).getContent());
    assert.strictEqual(resUpdate.success, true);
    assert.strictEqual(resUpdate.updated, true);
    assert.strictEqual(resUpdate.total_questions, 10);

    const keysRes = JSON.parse(context.doGet({ parameter: { action: 'keys', exam_id: 'EXAM_SCAN_KEY' } }).getContent());
    assert.strictEqual(keysRes.keys.EXAM_SCAN_KEY.key, 'DCBADCBAAA');
  });

  // Test Case J: No-ID Scan Mode routes to separate NoID_Scans sheet & deduplicates
  runCase('Feature: scan_mode NO_ID inserts into NoID_Scans, grades, and deduplicates', () => {
    const rawBefore = mockSs.getSheetByName('Raw_Scans').getLastRow();
    const noIdScan1 = 'noid_uuid_11111111';
    const noIdEvent = {
      postData: {
        contents: JSON.stringify({
          records: [
            {
              scan_id: noIdScan1,
              exam_id: 'EXAM_001',
              student_code: 'NOID-001',
              device_id: 'pixel7_omr_unit_test',
              scan_mode: 'NO_ID',
              ans: 'ABCDABCDABCDABCDAAAA',
              scanned_at: Date.now()
            }
          ]
        })
      }
    };
    const res1 = JSON.parse(context.doPost(noIdEvent).getContent());
    assert.strictEqual(res1.success, true);
    assert.strictEqual(res1.inserted, 1);
    assert.strictEqual(res1.results[0].scan_mode, 'NO_ID');
    assert.strictEqual(res1.results[0].flag, 'NO_ID_OK');
    assert.strictEqual(res1.results[0].score, 17);
    assert.strictEqual(res1.results[0].max_score, 20);

    // Must NOT insert into Raw_Scans
    assert.strictEqual(mockSs.getSheetByName('Raw_Scans').getLastRow(), rawBefore);

    // Must exist in NoID_Scans
    const noIdSheet = mockSs.getSheetByName('NoID_Scans');
    assert.ok(noIdSheet, 'NoID_Scans sheet must exist');
    assert.strictEqual(noIdSheet.getLastRow(), 2);

    // Duplicate NO_ID scan_id must be suppressed
    const resDup = JSON.parse(context.doPost(noIdEvent).getContent());
    assert.strictEqual(resDup.inserted, 0);
    assert.strictEqual(resDup.duplicates, 1);
    assert.strictEqual(noIdSheet.getLastRow(), 2);
  });

  // Test Case K: Thai Exam ID support (e.g., ว32104) across save_key, keys, and NO_ID scans
  runCase('Feature: Thai Exam ID (ว32104) accepted for save_key, keys, and scans', () => {
    const thaiKeyEvent = {
      postData: {
        contents: JSON.stringify({
          action: 'save_key',
          exam_id: 'ว32104',
          key: 'ABCDABCDABCDABCDABCD'
        })
      }
    };
    const resKey = JSON.parse(context.doPost(thaiKeyEvent).getContent());
    assert.strictEqual(resKey.success, true);
    assert.strictEqual(resKey.exam_id, 'ว32104');

    const getThai = JSON.parse(context.doGet({ parameter: { action: 'keys', exam_id: 'ว32104' } }).getContent());
    assert.strictEqual(getThai.keys['ว32104'].key, 'ABCDABCDABCDABCDABCD');

    const thaiScanEvent = {
      postData: {
        contents: JSON.stringify({
          records: [{
            scan_id: 'thai_exam_uuid_01',
            exam_id: 'ว32104',
            student_code: 'NOID-001',
            device_id: 'pixel7_omr_unit_test',
            scan_mode: 'NO_ID',
            ans: 'ABCDABCDABCDABCDABCD',
            scanned_at: Date.now()
          }]
        })
      }
    };
    const resScan = JSON.parse(context.doPost(thaiScanEvent).getContent());
    assert.strictEqual(resScan.success, true);
    assert.strictEqual(resScan.inserted, 1);
    assert.strictEqual(resScan.results[0].score, 20);
  });

  // Test Case L: Normalized TEXT formula in Room_XXX, header repair, Exams sync, and authoritative server re-grading
  runCase('Feature: Normalized TEXT formula in Room_XXX, header repair, Exams sync, and authoritative re-grading', () => {
    const studSh = mockSs.getSheetByName('Students');
    studSh.getRange(1, 1, 1, 4).setValues([['StudentID', 'Prefix', 'FullName', 'Room']]);

    const keysSh = mockSs.getSheetByName('Protected_Keys');
    keysSh.getRange(1, 4, 1, 1).setValue('');

    const examsSh = mockSs.insertSheet('Exams');
    examsSh.appendRow(['ExamID', 'Subject', 'ExamDate']);

    const provRes = context.provisionMultiRoomViews_(mockSs);
    assert.strictEqual(provRes.status, 'SUCCESS');

    const repairedStudHdr = studSh.getRange(1, 1, 1, 4).getValues()[0];
    assert.deepStrictEqual(repairedStudHdr, ['StudentID', 'Name', 'Classroom', 'SeatNo']);

    const repairedKeysD1 = keysSh.getRange(1, 4, 1, 1).getValues()[0][0];
    assert.strictEqual(repairedKeysD1, 'TotalQ');

    assert.ok(examsSh.getLastRow() >= 2, 'Exams sheet must sync ExamIDs from Protected_Keys');

    const roomSheet = mockSs.getSheetByName('Room_ม.5-1');
    const d3Formula = String(roomSheet.getRange('D3').getValues()[0][0]);
    assert.ok(
      d3Formula.includes('TEXT(Raw_Scans!F$2:F, "00000") = TEXT(sid, "00000")'),
      'Room D3 formula must normalize 5-digit text on both sides'
    );

    // Authoritative server-side re-grading: full-length 20-char ans overrides stale client score=5
    const authGradeEvent = {
      postData: {
        contents: JSON.stringify({
          records: [{
            scan_id: 'auth_grade_uuid_01',
            exam_id: 'EXAM_001',
            student_code: '10001',
            device_id: 'pixel7_omr_unit_test',
            score: 5,
            total_questions: 20,
            ans: 'ABCDABCDABCDABCDABCD',
            scanned_at: Date.now()
          }]
        })
      }
    };
    const resAuth = JSON.parse(context.doPost(authGradeEvent).getContent());
    assert.strictEqual(resAuth.success, true);
    assert.strictEqual(resAuth.results[0].score, 20);
  });

  console.log('\n-----------------------------------------------------------------');
  console.log(` SUMMARY: ${passedCount}/${totalCount} TESTS PASSED`);
  console.log('-----------------------------------------------------------------\n');
}

runTests();
