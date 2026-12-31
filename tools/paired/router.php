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
$grn = $_SERVER['REQUEST_METHOD'] === 'POST' && str_ends_with($path, '/grn');
$count = $_SERVER['REQUEST_METHOD'] === 'POST' && str_ends_with($path, '/reports/shift-close');
$financial = ['purchases', 'purchase_lines', 'vendor_payments', 'vendor_payment_allocations',
    'posting_batches', 'posting_lines'];
$economic = [...$financial, 'stock_movements', 'inventory_balances', 'inventory_cost_states',
    'goods_receipt_notes', 'goods_receipt_note_lines', 'inventory_operations', 'document_sequences'];
$fingerprint = static function (array $tables): string {
    $rows = [];
    foreach ($tables as $table) {
        $primary = match ($table) {
            'assistant_operations' => 'operation_ref',
            'assistant_customer_aliases' => 'revision',
            default => 'id',
        };
        $rows[$table] = Illuminate\Support\Facades\DB::table($table)->orderBy($primary)->get()->all();
    }
    return hash('sha256', serialize($rows));
};
if ($count) {
    $economic = [...$economic, 'money_accounts', 'money_transfers', 'expenses', 'customer_payments',
        'customer_payment_allocations', 'native_command_receipts'];
}
if ($lookup || $grn || $count) {
    $before = $fingerprint($economic);
}
if ($grn) {
    $db = Illuminate\Support\Facades\DB::class;
    $readBalances = static fn () => $db::table('inventory_balances as b')
        ->join('products as p', 'p.id', '=', 'b.product_id')
        ->join('warehouses as w', 'w.id', '=', 'b.warehouse_id')
        ->whereColumn('b.company_id', 'p.company_id')->whereColumn('w.company_id', 'p.company_id')
        ->where('p.sku', 'PAIR-PAID')->orderByDesc('w.is_transit')
        ->get(['b.quantity_base', 'w.is_transit', 'w.id as warehouse_id']);
    $initial = $readBalances();
    $payables = $fingerprint($financial);
}
// Represent TLS termination only in this nonce-guarded, disposable loopback fixture.
if (getenv("PAIRED_ASSISTANT") === "synthetic-only" && str_starts_with($path, "/api/mobile/assistant/") && $_SERVER["REMOTE_ADDR"] === "127.0.0.1") {
    $_SERVER["HTTPS"] = "on";
    foreach (['updates', 'records', 'catalog', 'drafts', 'directories', 'quotes', 'purchases',
        'amendments', 'inventory', 'corrections', 'openings', 'posting', 'receiving',
        'staff', 'payroll', 'payroll_reversals', 'staff_reports', 'statements', 'sharing', 'returns', 'stock_openings', 'aliases'] as $profile) {
        if (getenv('PAIRED_ASSISTANT_'.strtoupper($profile)) !== false && str_contains($path, '/'.$profile.'/')) {
            $extension = $profile;
            break;
        }
    }
    if (isset($extension)) {
        $gate = 'assistant_platform.'.$extension.'_enabled';
        $recordTables = [...$financial, 'stock_movements', 'inventory_balances', 'inventory_cost_states',
            'money_accounts', 'money_transfers', 'expenses', 'customer_payments', 'customer_payment_allocations',
            'inventory_lots', 'inventory_lot_balances', 'inventory_operations', 'sales_invoice_lot_allocations',
            'customer_payment_application_events', 'vendor_payment_application_events',
            'goods_receipt_notes', 'goods_receipt_note_lines'];
        $businessTables = ['customers', 'vendors', 'products', 'quotations', 'sales_invoices',
            'quotation_lines', 'sales_invoice_lines'];
        // Only confirmation may change existing business rows or consume a document number.
        if (!str_ends_with($path, '/confirm')) {
            $recordTables = [...$recordTables, ...$businessTables, 'product_units', 'product_barcodes',
                'document_sequences'];
        }
        if (in_array($extension, ['drafts', 'catalog'], true) && str_ends_with($path, '/confirm')) {
            $recordTables = [...$recordTables, 'document_sequences', 'product_units', 'product_barcodes', 'customers', 'vendors'];
            if ($extension === 'drafts') {
                $recordTables[] = 'products';
            } else {
                $recordTables = [...$recordTables, 'quotations', 'sales_invoices', 'quotation_lines', 'sales_invoice_lines'];
            }
        }
        if (in_array($extension, ['directories', 'quotes', 'purchases'], true)) {
            $recordTables = [...$recordTables, 'document_sequences', 'assistant_message_outbox', 'products',
                'product_units', 'product_barcodes', 'customers', 'vendors', 'quotation_lines', 'sales_invoices', 'sales_invoice_lines'];
            if ($extension !== 'quotes' || !str_ends_with($path, '/confirm')) {
                $recordTables[] = 'quotations';
            }
            if ($extension !== 'directories' || !str_ends_with($path, '/confirm')) {
                $recordTables = [...$recordTables, 'units', 'warehouses'];
            }
            if ($extension === 'purchases' && str_ends_with($path, '/confirm')) {
                $recordTables = array_diff($recordTables, ['purchases', 'purchase_lines']);
            }
            $businessTables = [...$businessTables, 'units', 'warehouses', 'purchases', 'purchase_lines'];
        }
        if (in_array($extension, ['amendments', 'inventory', 'corrections', 'openings', 'posting', 'receiving'], true)) {
            $recordTables = [...$recordTables, 'opening_trade_items', 'assistant_message_outbox'];
            if (str_ends_with($path, '/confirm')) {
                $allowed = match ($extension) {
                    'amendments' => ['purchases', 'purchase_lines'],
                    'inventory' => ['stock_movements', 'inventory_balances', 'inventory_operations'],
                    'openings' => ['opening_trade_items', 'posting_batches', 'posting_lines'],
                    default => ['stock_movements', 'inventory_balances', 'inventory_operations', 'inventory_cost_states',
                        'posting_batches', 'posting_lines', ...($extension === 'receiving' ? ['purchases', 'purchase_lines'] : []),
                        ...($extension === 'posting' ? ['sales_invoice_lot_allocations'] : [])],
                };
                $recordTables = array_diff($recordTables, $allowed);
            }
        }
        if (in_array($extension, ['staff', 'payroll', 'payroll_reversals', 'staff_reports', 'statements', 'aliases'], true)) {
            $recordTables = [...$recordTables, ...$businessTables, 'assistant_message_outbox', 'opening_trade_items',
                'employees', 'employee_advances', 'salary_entries', 'salary_payments', 'salary_advance_allocations',
                'salary_payment_allocations', 'document_sequences'];
            if (str_ends_with($path, '/confirm')) {
                $allowed = match ($extension) {
                    'staff' => ['employees'],
                    'payroll', 'payroll_reversals' => ['employee_advances', 'salary_entries', 'salary_payments',
                        'salary_advance_allocations', 'salary_payment_allocations', 'posting_batches', 'posting_lines', 'document_sequences'],
                    default => [],
                };
                $recordTables = array_diff($recordTables, $allowed);
            }
        }
        if (in_array($extension, ['returns', 'stock_openings'], true)) {
            $recordTables = [...$recordTables, ...$businessTables, 'assistant_message_outbox', 'opening_trade_items',
                'sales_returns', 'sales_return_lines', 'sales_return_lot_allocations', 'purchase_returns',
                'purchase_return_lines', 'purchase_return_allocations'];
            if (str_ends_with($path, '/confirm')) {
                $specific = $extension === 'returns'
                    ? ['sales_returns', 'sales_return_lines', 'sales_return_lot_allocations', 'purchase_returns',
                        'purchase_return_lines', 'purchase_return_allocations']
                    : ['inventory_lots', 'inventory_lot_balances'];
                $recordTables = array_diff($recordTables, [...$specific, 'stock_movements', 'inventory_balances',
                    'inventory_operations', 'inventory_cost_states', 'posting_batches', 'posting_lines']);
            }
        }
        $recordCounts = static fn () => array_map(
            static fn ($table) => Illuminate\Support\Facades\DB::table($table)->count(),
            $businessTables
        );
        if ($extension === 'aliases') {
            \Illuminate\Support\Facades\Http::preventStrayRequests();
            $recordTables = [...$recordTables, 'assistant_preferences', 'assistant_operations', 'public_shares'];
            if (str_ends_with($path, '/lookup')) {
                $recordTables[] = 'assistant_customer_aliases';
            }
        }
        if ($extension === 'sharing') {
            \Illuminate\Support\Facades\Http::preventStrayRequests();
            \Tests\Support\SyntheticStatementRecipient::configure();
            $gate = 'assistant_messaging.statement_sharing';
            $recordTables = [...$recordTables, 'public_shares', 'assistant_statement_consents', 'assistant_message_outbox'];
        }
        $countsBefore = $recordCounts();
        $recordBefore = $fingerprint($recordTables);
        if ($extension !== 'sharing' && str_ends_with($path, '/status')) {
            config([$gate => false]);
        }
    }
    if (getenv('PAIRED_ASSISTANT_PROFILES') !== false) {
        $verifiedAt = (int) file_get_contents(getenv('PAIRED_PRIVATE_DIR').'/audio-at');
        Tests\Support\AssistantPlatformFixture::pairedAudio($verifiedAt);
        config(['assistant_platform.catalogue_prices_enabled' => true]);
        $balanceRead = ($_SERVER['HTTP_X_ASSISTANT_BALANCE_CHOICES'] ?? null) === '1';
        $priceRead = ($_SERVER['HTTP_X_ASSISTANT_CATALOGUE_PRICE'] ?? null) === '1';
        if (str_ends_with($path, '/profiles/ask') && ($priceRead || getenv('PAIRED_ASSISTANT_FOLLOW_UP') === '1')) {
            \Illuminate\Support\Facades\Http::preventStrayRequests();
            $priceTables = [...$economic, 'products', 'product_units', 'sales_invoices', 'sales_invoice_lines',
                'quotations', 'quotation_lines', 'assistant_operations', 'customer_payments', 'money_accounts'];
            $priceBefore = $fingerprint($priceTables);
        }
    }
}
$app->handleRequest(Illuminate\Http\Request::capture());
if (isset($priceBefore)) {
    $unchanged = http_response_code() === 200 && hash_equals($priceBefore, $fingerprint($priceTables));
    $effect = ['unchanged' => $unchanged];
    if ($balanceRead) {
        $effect['selected'] = isset($_SERVER['HTTP_X_ASSISTANT_BALANCE_CHOICE']);
    } elseif (!$priceRead) {
        $effect['follow'] = ($_SERVER['HTTP_X_ASSISTANT_FOLLOW_UP'] ?? null) === '1';
    }
    file_put_contents(getenv('PAIRED_PRIVATE_DIR').($balanceRead ? '/balance-effects' : ($priceRead ? '/price-effects' : '/follow-up-effects')),
        json_encode($effect, JSON_THROW_ON_ERROR).PHP_EOL, FILE_APPEND | LOCK_EX);
}
if (isset($recordBefore)) {
    file_put_contents(getenv('PAIRED_PRIVATE_DIR').'/'.(['directories' => 'directory', 'aliases' => 'alias'][$extension] ?? rtrim($extension, 's')).'-effects',
        json_encode([
            'request' => $_SERVER['REQUEST_METHOD'].' '.basename($path).' '.http_response_code(),
            'enabled' => config($gate),
            'unchanged' => hash_equals($recordBefore, $fingerprint($recordTables)),
            'added' => array_map(static fn ($after, $before) => $after - $before, $recordCounts(), $countsBefore),
        ], JSON_THROW_ON_ERROR).PHP_EOL, FILE_APPEND | LOCK_EX);
}
if ($count) {
    $proof = [
        'key' => $_SERVER['HTTP_IDEMPOTENCY_KEY'] ?? null,
        'before' => $before, 'after' => $fingerprint($economic),
        'ids' => Illuminate\Support\Facades\DB::table('mobile_shift_closures')->orderBy('id')->pluck('public_id'),
    ];
    file_put_contents(getenv('PAIRED_PRIVATE_DIR').'/shift-count-proof', json_encode($proof, JSON_THROW_ON_ERROR).PHP_EOL, FILE_APPEND | LOCK_EX);
}
if ($lookup) {
    file_put_contents(getenv('PAIRED_PRIVATE_DIR').'/purchase-proof', $before.' '.$fingerprint($economic).PHP_EOL, FILE_APPEND);
}
if ($grn) {
    $proof = [
        'path' => $path, 'status' => http_response_code(), 'key' => $_SERVER['HTTP_IDEMPOTENCY_KEY'] ?? null,
        'before' => $before, 'after' => $fingerprint($economic),
        'financialBefore' => $payables, 'financialAfter' => $fingerprint($financial),
        'headers' => $db::table('goods_receipt_notes')->count(),
        'lines' => $db::table('goods_receipt_note_lines')->count(),
        'legs' => $db::table('stock_movements')->whereIn('movement_type', ['transfer_out', 'transfer_in'])->count(),
        'initial' => $initial, 'balances' => $readBalances(),
    ];
    file_put_contents(getenv('PAIRED_PRIVATE_DIR').'/grn-proof', json_encode($proof, JSON_THROW_ON_ERROR).PHP_EOL, FILE_APPEND | LOCK_EX);
}
