<?php

declare(strict_types=1);

$path = (string) (parse_url($_SERVER['REQUEST_URI'] ?? '/', PHP_URL_PATH) ?: '/');
if ($path === '/paired-ready') {
    echo getenv('PAIRED_HTTP_NONCE');
    return;
}
register_shutdown_function(static function () use ($path): void {
    $method = (string) ($_SERVER['REQUEST_METHOD'] ?? 'GET');
    $status = http_response_code();
    error_log(sprintf('[paired-http] %s %s -> %s', $method, $path, $status === false ? 'unknown' : (string) $status));
});
$app = require __DIR__.'/boot.php';
// Hash the owned disposable database around the actual recovery request.
$lookup = $_SERVER['REQUEST_METHOD'] === 'POST' && str_ends_with($path, '/purchases/recovery');
$fingerprint = static function (): string {
    $rows = [];
    foreach (['purchases', 'purchase_lines', 'vendor_payments', 'vendor_payment_allocations',
        'stock_movements', 'inventory_balances', 'inventory_cost_states', 'posting_batches', 'posting_lines'] as $table) {
        $rows[$table] = Illuminate\Support\Facades\DB::table($table)->orderBy('id')->get()->all();
    }
    return hash('sha256', serialize($rows));
};
if ($lookup) {
    $before = $fingerprint();
}
$app->handleRequest(Illuminate\Http\Request::capture());
if ($lookup) {
    file_put_contents(getenv('PAIRED_PRIVATE_DIR').'/purchase-proof', $before.' '.$fingerprint().PHP_EOL, FILE_APPEND);
}
