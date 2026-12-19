// फॉलोअप SMS स्क्रिप्ट (नया वर्ज़न)
// इसी Apps Script प्रोजेक्ट का पुराना पूरा कोड हटाकर यह पूरा कोड डालें।
// फिर: Deploy > Manage deployments > (पेंसिल) Edit > Version: New version > Deploy
// (/exec लिंक वही रहेगा, ऐप में बदलना नहीं पड़ेगा)

const SHEET_IDS = ['11Q1-ECnOLCpDolDfp99HgKyjOf71p4VZmGjDCp6NUNs'];

// खाली छोड़ें तो कोई पासवर्ड जाँच नहीं। भरें तो ऐप की सेटिंग में "पासवर्ड" वही डालें।
const PASSWORD = '';

// ट्रैकर शीट में यह टैब अपने-आप बनेगा। उसकी B1 सेल में अपने-आप भेजने के समय लिखें।
const SETTINGS_SHEET = 'followup_settings';
const DEFAULT_TIMES = '08:00, 17:00';

// आपकी शीट के कॉलम के नाम (पहली लाइन) इनमें से कोई हो
const COLS = {
  name:  ['name', 'patient name', 'नाम'],
  phone: ['mobile', 'phone', 'mobile number', 'मोबाइल'],
  date:  ['follow_up डेट', 'follow_up date', 'follow_up_date', 'followup date'],
  time:  ['followup time', 'time', 'समय']
};

function doGet(e) {
  const p = (e && e.parameter) || {};
  if (PASSWORD && p.key !== PASSWORD) return out({ error: 'password' });

  if (p.action === 'settings') return out({ times: getTimes() });

  if (p.action === 'sent') {
    const r = String(p.ref).split('|');
    if (SHEET_IDS.indexOf(r[0]) < 0) return out({ error: 'ref' });
    const sh = SpreadsheetApp.openById(r[0]).getSheetByName(r[1]);
    const head = sh.getRange(1, 1, 1, sh.getLastColumn()).getValues()[0];
    let c = head.indexOf('SMS Sent') + 1;
    if (!c) { c = head.length + 1; sh.getRange(1, c).setValue('SMS Sent'); }
    sh.getRange(Number(r[2]), c).setValue(r[3]);
    return out({ ok: true });
  }

  // all=1 हो तो वे नाम भी आते हैं जिन पर "SMS Sent" लग चुका है (दोबारा भेजने के लिए)
  return out({ items: tomorrow(p.all === '1'), times: getTimes() });
}

// अपने-आप भेजने के समय। शीट के followup_settings टैब की B1 सेल से, जैसे: 08:00, 13:00, 17:00
function getTimes() {
  try {
    const ss = SpreadsheetApp.openById(SHEET_IDS[0]);
    let sh = ss.getSheetByName(SETTINGS_SHEET);
    if (!sh) {
      sh = ss.insertSheet(SETTINGS_SHEET);
      sh.getRange(1, 2).setNumberFormat('@');
      sh.getRange(1, 1, 1, 3).setValues([[
        'अपने-आप भेजने के समय (कॉमा से अलग)', DEFAULT_TIMES, 'जितने चाहें समय लिखें, जैसे 08:00, 13:00, 17:00'
      ]]);
    }
    const t = String(sh.getRange(1, 2).getDisplayValue()).trim();
    return t || DEFAULT_TIMES;
  } catch (err) {
    return DEFAULT_TIMES;
  }
}

function tomorrow(all) {
  const tz = Session.getScriptTimeZone();
  const day = new Date(Date.now() + 86400000);
  const want = Utilities.formatDate(day, tz, 'yyyy-MM-dd');
  const nice = Utilities.formatDate(day, tz, 'dd/MM/yyyy');
  const items = [];
  SHEET_IDS.forEach(id => SpreadsheetApp.openById(id).getSheets().forEach(sh => {
    const range = sh.getDataRange();
    const v = range.getValues(), d = range.getDisplayValues();
    const head = d[0].map(h => h.trim().toLowerCase());
    const col = k => head.findIndex(h => COLS[k].indexOf(h) >= 0);
    const n = col('name'), ph = col('phone'), dt = col('date'), tm = col('time');
    const done = head.indexOf('sms sent');
    if (ph < 0 || dt < 0) return;
    for (let i = 1; i < v.length; i++) {
      if (iso(v[i][dt], tz) !== want) continue;
      const sent = done >= 0 && iso(v[i][done], tz) === want;
      if (sent && !all) continue;
      const time = tm >= 0 && d[i][tm] ? ' ' + d[i][tm] + ' बजे' : '';
      const name = n >= 0 ? d[i][n] : '';
      items.push({
        name: name,
        phone: d[i][ph], date: want, sent: sent,
        ref: [id, sh.getName(), i + 1, want].join('|'),
        message: 'नमस्ते ' + name + ', आपका फॉलोअप ' + nice + time + ' को है। कृपया समय पर आएँ।'
      });
    }
  }));
  return items;
}

// तारीख को yyyy-MM-dd में बदलता है (dd/mm/yyyy भी चलता है)
function iso(x, tz) {
  if (x instanceof Date) return Utilities.formatDate(x, tz, 'yyyy-MM-dd');
  const s = String(x).trim();
  let m = s.match(/^(\d{1,2})[\/.-](\d{1,2})[\/.-](\d{4})$/);
  if (m) return m[3] + '-' + ('0' + m[2]).slice(-2) + '-' + ('0' + m[1]).slice(-2);
  return /^\d{4}-\d{2}-\d{2}$/.test(s) ? s : '';
}

function out(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}
