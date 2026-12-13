// Family Home TV launcher: shares your open Google Tasks with your TV.
// It only READS tasks, and only answers requests that carry the private key below.

const KEY = 'PUT-YOUR-OWN-LONG-RANDOM-KEY-HERE';

function doGet(e) {
  if (!e || !e.parameter || e.parameter.key !== KEY) {
    return json({ error: 'not allowed' });
  }
  const tasks = [];
  const lists = (Tasks.Tasklists.list({ maxResults: 20 }).items) || [];
  for (const list of lists) {
    const items = (Tasks.Tasks.list(list.id, {
      showCompleted: false,
      showHidden: false,
      maxResults: 50,
    }).items) || [];
    for (const t of items) {
      if (t.title && t.title.trim()) {
        tasks.push({ title: t.title.trim(), due: t.due || null, list: list.title });
      }
    }
  }
  return json({ tasks: tasks });
}

function json(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}
