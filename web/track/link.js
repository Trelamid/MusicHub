'use strict';
(() => {
    // No redirects, account data, network calls or remote JavaScript.
    const values = window.location.search.slice(1).split('&').filter(value => value.split('=', 1)[0] === 'v').map(value => value.slice(2));
    const open = document.getElementById('open');
    const youtube = document.getElementById('youtube');
    if (values.length !== 1 || !/^[A-Za-z0-9_-]{11}$/.test(values[0])) {
        document.getElementById('status').textContent = 'Некорректная ссылка на трек.';
        return;
    }
    const id = values[0];
    open.href = 'musichub://track/' + id;
    youtube.href = 'https://www.youtube.com/watch?v=' + id;
    open.hidden = false;
    youtube.hidden = false;
})();
