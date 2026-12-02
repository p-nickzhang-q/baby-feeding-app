const previewStarted = Date.now();
const previewMinute = 10 * 60 + 38;
const datePart = '2026-12-01';
const previewDate = new Date(`${datePart}T10:38:24`).getTime();
const previewNow = () => previewDate + Date.now() - previewStarted;
const localTime = (timestamp) => {
  const d = new Date(timestamp);
  return d.getHours() * 60 + d.getMinutes();
};
const readTime = (id) => $(id).value ? toMinutes($(id).value) : null;
const pad = (n) => String(n).padStart(2,'0');
const duration = (minutes) => minutes >= 60 ? `${Math.floor(minutes/60)} 小时 ${minutes%60} 分` : `${minutes} 分钟`;
const agoLabel = (minutes) => minutes <= 0 ? '刚刚' : `${duration(minutes)}前`;

function insertEvent(row, time) {
  row.querySelector('time').textContent=fmt(time);
  row.querySelector('small').textContent=agoLabel(previewMinute-time);
  const next = all('#events li').find((item) => toMinutes(item.querySelector('time').textContent) <= time);
  $('events').insertBefore(row,next||null);
}
function updateLogCount() { $('log-count').textContent = `最近 ${$('events').children.length} 条`; }
function addCareEvent(icon, title, detail, time) {
  const row = $('demo-meal').cloneNode(true);
  row.removeAttribute('id');
  row.querySelector('use').setAttribute('href',`#${icon}`);
  row.querySelector('.event-icon').classList.toggle('peach',icon==='diaper');
  row.querySelector('strong').textContent=title;
  row.querySelector('p').textContent=detail;
  insertEvent(row,time);
  updateLogCount();
  dayOffset=0;
  samplingDate();
}

let sleepStart = new Date(`${datePart}T10:00:00`).getTime();
let lastSleepEnd = new Date(`${datePart}T09:35:00`).getTime();
let sleepMinutes = 150;
let manually = false;
function sleepRangeLabel(from,to) {
  const start=new Date(from), end=new Date(to);
  const spansDates=start.toDateString()!==end.toDateString();
  const label = (d) => `${spansDates ? `${d.getMonth()+1}/${d.getDate()} ` : ''}${fmt(localTime(d))}`;
  return `${label(start)} – ${label(end)} · ${duration(Math.floor((to-from)/60000))}`;
}
function updateSleep() {
  pressed($('sleep-live'),!manually);
  pressed($('sleep-manual'),manually);
  $('sleep-time-fields').hidden= !manually;
  $('sleep-from').disabled=$('sleep-to').disabled= !manually;
  $('sleep-state').textContent=sleepStart ? '正在睡' : '当前没有进行中的睡眠';
  $('sleep-hint').textContent=sleepStart ? `${fmt(localTime(sleepStart))} 入睡 · 离开页面会继续计时` : '宝宝睡着时，点下方开始计时';
  $('sleep-mode-hint').textContent=manually ? '填宝宝实际入睡和醒来的日期与时间。' : sleepStart ? '手动补记上一次睡眠，不会中断当前计时。' : '可实时开始，也可补记已经结束的睡眠。';
  $('sleep-save').textContent=manually ? '保存睡眠记录' : sleepStart ? '宝宝醒了' : '宝宝睡了';
  $('sleep-feedback').textContent=manually ? '按实际醒来时间更新间隔提醒起点' : sleepStart ? '点一下就结束计时并保存' : '点一下就开始计时';
  $('sleep-shortcut').querySelector('span').textContent=sleepStart ? '睡眠中' : '睡眠';
  refreshSleepTimer();
}
function refreshSleepTimer() {
  const seconds=sleepStart ? Math.max(0,Math.floor((previewNow()-sleepStart)/1000)) : 0;
  $('sleep-timer').textContent=`${pad(Math.floor(seconds/3600))}:${pad(Math.floor(seconds/60)%60)}:${pad(seconds%60)}`;
}
for (const [id,manualMode] of [['sleep-live',false],['sleep-manual',true]]) {
  $(id).onclick = () => { manually=manualMode; updateSleep(); };
}
$('sleep-form').onsubmit = (event) => {
  event.preventDefault();
  if (!manually && !sleepStart) {
    sleepStart=previewNow(); updateSleep(); toast('已开始睡眠计时（仅预览）'); return;
  }
  const from=manually ? new Date($('sleep-from').value).getTime() : sleepStart;
  const to=manually ? new Date($('sleep-to').value).getTime() : previewNow();
  if (!Number.isFinite(from) || !Number.isFinite(to) || to<=from || to>previewNow()) {
    $('sleep-feedback').textContent='醒来时间须晚于入睡，且不能晚于当前时间。'; return;
  }
  if (manually && sleepStart && to>sleepStart) {
    $('sleep-feedback').textContent='这段时间与当前睡眠重叠，请检查补记时间。'; return;
  }
  if (!manually) sleepStart=null;
  const todayStart=new Date(`${datePart}T00:00:00`).getTime();
  const todayEnd=todayStart+86400000;
  const detail=sleepRangeLabel(from,to);
  if (to>lastSleepEnd) { lastSleepEnd=to; $('last-sleep').textContent=detail; }
  updateSleep();
  if (to>=todayStart && to<todayEnd) {
    sleepMinutes+=Math.max(0,Math.floor((to-Math.max(todayStart,from))/60000));
    $('sleep-hours').textContent=String(Math.round(sleepMinutes/6)/10);
    addCareEvent('moon','睡眠',detail,localTime(to));
    jump('home'); toast('已保存 1 条睡眠记录（仅预览）');
  } else {
    $('sleep-feedback').textContent='预览仅展示 12 月 1 日结束的记录。';
  }
};
setInterval(refreshSleepTimer,1000);

let diaperType='尿 + 便';
let lastDiaper=590;
let diaperCount=3;
all('[data-diaper]').forEach((button) => button.onclick = () => {
  diaperType=button.dataset.diaper;
  all('[data-diaper]').forEach((choice)=>pressed(choice,choice===button));
  $('diaper-feedback').textContent=`${diaperType}算 1 次更换`;
});
$('diaper-form').onsubmit = (event) => {
  event.preventDefault();
  const time=readTime('diaper-time');
  if (time===null || time>previewMinute) { $('diaper-feedback').textContent='更换时间不能晚于示例当前时间 10:38。'; return; }
  if (time>=lastDiaper) {
    lastDiaper=time;
    $('diaper-age').textContent=time===previewMinute ? '刚刚' : String(previewMinute-time);
    $('diaper-age-unit').hidden=time===previewMinute;
    $('last-diaper').textContent=`${fmt(time)} · ${diaperType}`;
  }
  $('diaper-count').textContent=++diaperCount;
  addCareEvent('diaper','换尿布',[diaperType,$('diaper-note').value.trim()].filter(Boolean).join(' · '),time);
  $('diaper-note').value='';
  jump('home'); toast('已保存 1 条尿布记录（仅预览）');
};

let lastPump=540;
function reminderAt(time) { return `${time>=1440 ? '明天 ' : ''}${fmt(time)}`; }
function updatePumpPreview() {
  const time=readTime('pump-time'), interval=intervalMinutes();
  let headline, detail;
  if (time===null || time>previewMinute) {
    headline='请检查时间'; detail='实际吸奶时间不能晚于 10:38（示例）。';
  } else if (!rolling) {
    headline='提醒时间不变'; detail='已选择固定时刻，不随记录变动。';
  } else if (interval===null) {
    headline='先设置提醒间隔'; detail='仍可保存吸奶记录。';
  } else if (time<=reminderBase.time) {
    headline=`${reminderAt(reminderBase.time+interval)} · 不变`; detail='已有同一时间或更晚的亲喂或吸奶记录。';
  } else {
    headline=`${reminderAt(reminderBase.time+interval)} → ${reminderAt(time+interval)}`;
    detail='按本次实际吸奶时间重新起算';
  }
  $('pump-reminder-preview').textContent=headline;
  $('pump-reminder-detail').textContent=detail;
  $('pump-save').disabled=time===null || time>previewMinute;
}
$('pump-time').oninput=updatePumpPreview;
$('pump-form').onsubmit = (event) => {
  event.preventDefault();
  const time=readTime('pump-time');
  if (time===null || time>previewMinute) return;
  const amount=$('pump-amount').value;
  const detail=amount ? `吸出 ${amount} mL` : '未填写奶量';
  if (time>=lastPump) {
    lastPump=time; $('last-pump-time').textContent=fmt(time); $('last-pump-detail').textContent=`今天 · ${detail}`;
  }
  advanceReminder(time,'吸奶');
  addCareEvent('drop','吸奶',[detail,$('pump-note').value.trim()].filter(Boolean).join(' · '),time);
  $('pump-note').value='';
  updateReminder();
  jump('home'); toast('已保存 1 条吸奶记录（仅预览）');
};
updateSleep();
updatePumpPreview();
