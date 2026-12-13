/**
 * PRODUCTION-GRADE HYBRID OMR EXAM SYSTEM — TEMPLATE GENERATOR CONFIG
 * Architecture Specification v6 (Phase 2)
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */

const TEMPLATE_CONFIG = {
  CREDIT: 'จัดทำโดย ครูสุวรรณษา เดชรักษา',
  PAGE: {
    FORMAT: 'a4',
    ORIENTATION: 'portrait',
    WIDTH_MM: 210.0,
    HEIGHT_MM: 297.0
  },
  FIDUCIALS: {
    // Margins from paper edge to outer edge of fiducials
    MARGIN_X_MM: 12.0,
    MARGIN_Y_MM: 12.0,
    // Asymmetric Top-Left corner marker for rotation detection (90/180/270 deg)
    TOP_LEFT: { WIDTH_MM: 14.0, HEIGHT_MM: 14.0 },
    // Other 3 corner markers
    STANDARD: { WIDTH_MM: 8.0, HEIGHT_MM: 8.0 }
  },
  TIMING_TRACKS: {
    // Asymmetric Dual-Sided Timing Bars
    LEFT_BAR: { WIDTH_MM: 5.0, HEIGHT_MM: 1.6 },
    RIGHT_BAR: { WIDTH_MM: 3.0, HEIGHT_MM: 1.6 },
    MARGIN_LEFT_X_MM: 16.0,
    MARGIN_RIGHT_X_MM: 194.0 - 3.0
  },
  STUDENT_ID: {
    DIGITS: 5,
    START_X_MM: 32.0,
    START_Y_MM: 41.0,
    COL_SPACING_MM: 7.2,
    ROW_SPACING_MM: 4.8,
    BUBBLE_RADIUS_MM: 2.1
  },
  BUBBLES: {
    RADIUS_MM: 2.3,
    BORDER_COLOR: '#666666',
    TEXT_COLOR: '#555555',
    LINE_WIDTH_MM: 0.25
  },
  PRESETS: {
    '20_QUESTIONS_4_CHOICES': {
      questions: 20,
      choices: ['A', 'B', 'C', 'D'],
      columns: 1,
      startY: 112.0,
      rowHeight: 7.6,
      choiceSpacing: 9.0
    },
    '40_QUESTIONS_4_CHOICES': {
      questions: 40,
      choices: ['A', 'B', 'C', 'D'],
      columns: 2,
      startY: 112.0,
      rowHeight: 7.6,
      choiceSpacing: 8.5
    },
    '60_QUESTIONS_4_CHOICES': {
      questions: 60,
      choices: ['A', 'B', 'C', 'D'],
      columns: 2,
      startY: 112.0,
      rowHeight: 5.35,
      choiceSpacing: 7.5
    },
    '40_QUESTIONS_5_CHOICES': {
      questions: 40,
      choices: ['A', 'B', 'C', 'D', 'E'],
      columns: 2,
      startY: 112.0,
      rowHeight: 7.6,
      choiceSpacing: 7.5
    },
    // Thai Presets (ก, ข, ค, ง, จ, ฉ)
    '40_QUESTIONS_4_CHOICES_TH': {
      questions: 40,
      choices: ['ก', 'ข', 'ค', 'ง'],
      columns: 2,
      startY: 112.0,
      rowHeight: 7.6,
      choiceSpacing: 8.5
    },
    '20_QUESTIONS_4_CHOICES_TH': {
      questions: 20,
      choices: ['ก', 'ข', 'ค', 'ง'],
      columns: 1,
      startY: 112.0,
      rowHeight: 7.6,
      choiceSpacing: 9.0
    },
    '60_QUESTIONS_4_CHOICES_TH': {
      questions: 60,
      choices: ['ก', 'ข', 'ค', 'ง'],
      columns: 2,
      startY: 112.0,
      rowHeight: 5.35,
      choiceSpacing: 7.5
    },
    '40_QUESTIONS_5_CHOICES_TH': {
      questions: 40,
      choices: ['ก', 'ข', 'ค', 'ง', 'จ'],
      columns: 2,
      startY: 112.0,
      rowHeight: 7.6,
      choiceSpacing: 7.5
    },
    // 4-Column Layout Presets (~100 questions)
    '100_QUESTIONS_4_CHOICES_TH': {
      questions: 100,
      choices: ['ก', 'ข', 'ค', 'ง'],
      columns: 4,
      startY: 112.0,
      rowHeight: 6.2,
      choiceSpacing: 6.2
    },
    '100_QUESTIONS_4_CHOICES': {
      questions: 100,
      choices: ['A', 'B', 'C', 'D'],
      columns: 4,
      startY: 112.0,
      rowHeight: 6.2,
      choiceSpacing: 6.2
    },
    '80_QUESTIONS_4_CHOICES_TH': {
      questions: 80,
      choices: ['ก', 'ข', 'ค', 'ง'],
      columns: 4,
      startY: 112.0,
      rowHeight: 7.5,
      choiceSpacing: 6.2
    },
    '80_QUESTIONS_4_CHOICES': {
      questions: 80,
      choices: ['A', 'B', 'C', 'D'],
      columns: 4,
      startY: 112.0,
      rowHeight: 7.5,
      choiceSpacing: 6.2
    }
  },

  /**
   * Generates custom dynamic preset configuration for any number of questions,
   * choices, columns, and choice language (Thai: ก-ฮ, English: A-F, Numeric: 1-6)
   * with automated geometric fitting for A4.
   */
  createCustomPreset(questions = 40, choicesCount = 4, columns = 2, choiceType = 'TH') {
    const qCount = Math.max(1, Math.min(120, parseInt(questions, 10) || 40));
    const cCount = Math.max(2, Math.min(6, parseInt(choicesCount, 10) || 4));
    const colCount = Math.max(1, Math.min(4, parseInt(columns, 10) || 2));

    const thaiChoices = ['ก', 'ข', 'ค', 'ง', 'จ', 'ฉ'];
    const engChoices = ['A', 'B', 'C', 'D', 'E', 'F'];
    const numChoices = ['1', '2', '3', '4', '5', '6'];

    let sourceChoices = thaiChoices;
    if (choiceType === 'EN') {
      sourceChoices = engChoices;
    } else if (choiceType === 'NUM') {
      sourceChoices = numChoices;
    }

    const choices = sourceChoices.slice(0, cCount);
    const rowsPerCol = Math.ceil(qCount / colCount);

    // Questions start comfortably at Y = 112.0 mm, leaving 11 mm gap below the top cards
    // Available height between Y = 112.0 mm and Y = 265.0 mm (up to ~153.0 mm available)
    const availableHeightMm = colCount >= 4 ? 150.0 : 160.0;
    const computedRowHeight = Math.min(8.0, Math.max(4.8, availableHeightMm / (rowsPerCol > 1 ? rowsPerCol - 1 : 1)));

    // Calculate horizontal choice spacing based on column width
    const colWidthMm = 168.0 / colCount;
    const availableChoiceWidth = colWidthMm - (colCount >= 4 ? 12.0 : 14.0);
    const maxSpacing = colCount >= 4 ? 6.5 : (colCount === 3 ? 7.8 : 9.5);
    const computedChoiceSpacing = Math.min(maxSpacing, Math.max(4.8, availableChoiceWidth / (cCount - 1 || 1)));

    return {
      questions: qCount,
      choices: choices,
      choiceType: choiceType,
      columns: colCount,
      startY: 112.0,
      rowHeight: parseFloat(computedRowHeight.toFixed(2)),
      choiceSpacing: parseFloat(computedChoiceSpacing.toFixed(2))
    };
  }
};

// Export for Node.js testing and Browser window
if (typeof module !== 'undefined' && module.exports) {
  module.exports = TEMPLATE_CONFIG;
}

