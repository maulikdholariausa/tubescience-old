const naturalOrder = new Intl.Collator('en', {numeric: true});

for (const table of document.querySelectorAll('table[data-sortable]')) {
    const body = table.tBodies[0];
    const headers = [...table.tHead.rows[0].cells];

    for (const header of headers) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'sort-button';
        button.textContent = header.textContent.trim();

        const indicator = document.createElement('span');
        indicator.className = 'sort-indicator';
        indicator.setAttribute('aria-hidden', 'true');
        indicator.textContent = '↕';
        button.append(indicator);
        header.replaceChildren(button);

        button.addEventListener('click', () => {
            const column = header.cellIndex;
            const numeric = header.dataset.sortType === 'integer';
            const ascending = header.getAttribute('aria-sort') !== 'ascending';
            const rows = [...body.rows].filter(row => row.cells.length === headers.length)
                .map(row => {
                    const text = row.cells[column].textContent.trim();
                    return {row, key: numeric ? BigInt(text) : text};
                });

            rows.sort((left, right) => {
                const order = numeric
                    ? Number(left.key > right.key) - Number(left.key < right.key)
                    : naturalOrder.compare(left.key, right.key);
                return ascending ? order : -order;
            });

            for (const {row} of rows) {
                body.append(row);
            }
            const previous = headers.find(cell => cell.hasAttribute('aria-sort'));
            if (previous && previous !== header) {
                previous.removeAttribute('aria-sort');
                previous.querySelector('.sort-indicator').textContent = '↕';
            }
            header.setAttribute('aria-sort', ascending ? 'ascending' : 'descending');
            indicator.textContent = ascending ? '↑' : '↓';
        });
    }
}
