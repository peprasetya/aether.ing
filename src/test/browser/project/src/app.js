// Loads the recipes and draws them
const API = '/api/recipes';

async function loadRecipes(page)
{
  const answer = await fetch(API + '?page=' + page);
  if (!answer.ok) throw new Error('HTTP ' + answer.status);
  return answer.json();
}

function draw(recipes)
{
  const list = document.getElementById('list');
  for (const r of recipes)
  {
    const li = document.createElement('li');
    li.textContent = r.title + ' (' + r.minutes + ' min)';
    list.appendChild(li);
  }
}

loadRecipes(1).then(draw).catch(console.error);
