<?php

declare(strict_types=1);

use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;

if (!isset($scope, $owner, $company, $dir) || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing isolated inventory context.');
}
$before = json_decode(file_get_contents($dir.'/before-returns.json'), true, flags: JSON_THROW_ON_ERROR);
$events = json_decode(file_get_contents($dir.'/returns-result.json'), true, flags: JSON_THROW_ON_ERROR);
$posted = json_decode(file_get_contents($dir.'/posting-result.json'), true, flags: JSON_THROW_ON_ERROR);
$refs = DB::table('assistant_operations')->where($scope)->pluck('operation_ref');
$delivery = DB::table('assistant_delivery_intents')->whereIn('operation_ref', $refs)->where('channel', 'native');
if ($before['verified_approvals'] !== 48 || $refs->count() !== 51 || (clone $delivery)->count() !== 51
    || $delivery->distinct()->count('operation_ref') !== 51 || array_column($events, 'action') !== [
        'sale.return', 'purchase.return', 'stock.opening',
    ]) {
    throw new RuntimeException('Wrong inventory sequence or repeated approval.');
}
$rows = static fn (string $table) => DB::table($table)->where($scope);
$movementIds = $batchIds = $lineIds = $added = [];
foreach ($events as $index => $event) {
    $op = $rows('assistant_operations')->where('operation_ref', $event['operation_ref'])->sole();
    if ($op->state !== 'committed' || $op->channel !== 'native' || $op->actor_id !== $owner->id
        || (int) $op->revision !== 1 || $op->action_family !== $event['action']) {
        throw new RuntimeException('Wrong native inventory approval.');
    }
    foreach (['client_event_id', 'request_key', 'review_ref', 'payload_digest', 'review_digest'] as $field) {
        if ($op->{$field} !== $event[$field]) {
            throw new RuntimeException('Recovered another approval.');
        }
    }
    $record = $event['record'];
    $type = ['sales_return', 'purchase_return', 'opening_stock'][$index];
    if ($index === 2) {
        $movement = $rows('stock_movements')->where('public_id', $record['id'])->sole();
        $sourceId = $movement->id;
        $lot = $rows('inventory_lots')->where('id', $movement->lot_id)->sole();
        $added['inventory_lots'] = [$lot->id];
        if ($lot->expiry_date !== (new DateTimeImmutable($data['shop_date']))->modify('+1 year')->format('Y-m-d')
            || $lot->lot_number !== '00007' || $lot->product_id !== $movement->product_id
            || !BigDecimal::of($movement->value_delta_base)->isEqualTo('6.50')) {
            throw new RuntimeException('Incorrect initial lot or value.');
        }
    } else {
        $sale = $index === 0;
        $source = $rows($sale ? 'sales_invoices' : 'purchases')->where('public_id', $posted[$sale ? 3 : 1]['record']['id'])->sole();
        $return = $rows($type.'s')->where('public_id', $record['id'])->sole();
        $sourceId = $return->id;
        $movement = $rows('stock_movements')->where('source_type', $type)->where('source_id', $sourceId)->sole();
        $line = $rows($type.'_lines')->where($type.'_id', $sourceId)->sole();
        $table = $sale ? 'sales_return_lot_allocations' : 'purchase_return_allocations';
        $allocation = $rows($table)->where($type.'_id', $sourceId)->sole();
        $added[$type.'s'] = [$sourceId];
        $added[$type.'_lines'] = [$line->id];
        $added[$table] = [$allocation->id];
        if ($sale) {
            $invoice = App\Models\SalesInvoice::where($scope)->whereKey($source->id)->sole();
            if (!$invoice->calculateOutstanding()->isEqualTo('25.00')) {
                throw new RuntimeException('Unexpected receivable after return.');
            }
        } else {
            $position = App\Models\Purchase::where($scope)->whereKey($source->id)->sole()->payablePosition();
            if (!$position->rawPosition->isEqualTo('3.06') || !$position->basePosition->isEqualTo('3.06')) {
                throw new RuntimeException('Unexpected payable after return.');
            }
        }
        if ($allocation->{$type.'_line_id'} !== $line->id || $allocation->stock_movement_id !== $movement->id
            || !BigDecimal::of($allocation->{$sale ? 'quantity_allocated_base' : 'quantity_base'})->isEqualTo($sale ? 1 : 10)
            || $return->return_number !== $record['number'] || $return->status !== 'posted'
            || $return->{$sale ? 'sales_invoice_id' : 'purchase_id'} !== $source->id
            || !BigDecimal::of($return->grand_total_currency)->isEqualTo($sale ? '25.00' : '1.02')
        ) {
            throw new RuntimeException('Wrong source or return credit.');
        }
    }
    $product = $rows('products')->where('sku', $index === 2 ? 'BOOK-01' : 'ST-301')->sole();
    $batch = $rows('posting_batches')->where('source_type', $type)->where('source_id', $sourceId)->sole();
    if ($batch->status !== 'posted' || $movement->source_type !== $type || $movement->product_id !== $product->id
        || $movement->warehouse_id !== $rows('warehouses')->where('code', $data['warehouse_code'])->sole()->id
        || !BigDecimal::of($movement->quantity_delta_base)->isEqualTo([1, -10, 2][$index])) {
        throw new RuntimeException('Wrong inventory or ledger result.');
    }
    $pairs = match ($index) {
        0 => [['sales_returns', 'accounts_receivable', '25.00'], ['inventory', 'cogs', $movement->value_delta_base]],
        1 => [['accounts_payable', 'inventory', '1.02']],
        2 => [['inventory', 'opening_balance_equity', '6.50']],
    };
    if ($index === 1) {
        $difference = BigDecimal::of($movement->value_delta_base)->negated()->minus('1.02');
        if (!$difference->isZero()) {
            $pairs[] = $difference->isPositive() ? ['cogs', 'inventory', $difference]
                : ['inventory', 'cogs', $difference->negated()];
        }
    }
    $entries = DB::table('posting_lines as l')->join('ledger_accounts as a', 'a.id', '=', 'l.ledger_account_id')
        ->where('l.posting_batch_id', $batch->id)->where('a.company_id', $company->id)
        ->orderBy('l.line_number')->get(['l.id', 'a.system_key', 'l.debit_base', 'l.credit_base']);
    if ($entries->count() !== 2 * count($pairs)) {
        throw new RuntimeException('Unexpected journal size.');
    }
    foreach ($pairs as [$debit, $credit, $amount]) {
        $value = BigDecimal::of($amount);
        foreach ([[$debit, 'debit_base', 'credit_base'], [$credit, 'credit_base', 'debit_base']] as [$key, $side, $other]) {
            $line = $entries->shift();
            if ($line->system_key !== $key || !$value->isPositive() || !$value->isEqualTo($line->{$side})
                || !BigDecimal::of($line->{$other})->isZero()) {
                throw new RuntimeException('Unexpected return or initial inventory journal.');
            }
            $lineIds[] = $line->id;
        }
    }
    $movementIds[] = $movement->id;
    $batchIds[] = $batch->id;
}
$expectedIds = $added + [
    'stock_movements' => $movementIds,
    'posting_batches' => $batchIds,
    'posting_lines' => $lineIds,
    'inventory_operations' => $rows('stock_movements')->whereIn('id', $movementIds)->pluck('inventory_operation_id')->all(),
    'opening_trade_items' => [], 'sales_invoice_lot_allocations' => [],
];
checkPostingEvidence($before['checkpoint'], $expectedIds);
unset($before['checkpoint']);
$standard = ['capabilities 200', 'prepare 200', 'confirm 200', 'status 403', 'status 200'];
foreach (['return' => [...$standard, ...$standard], 'stock_opening' => $standard] as $profile => $expected) {
    $logs = file($dir.'/'.$profile.'-effects', FILE_IGNORE_NEW_LINES);
    if (count($logs) !== count($expected)) {
        throw new RuntimeException('Unexpected inventory request count.');
    }
    foreach ($expected as $index => $request) {
        $effect = json_decode($logs[$index], true, flags: JSON_THROW_ON_ERROR);
        if (!$effect['unchanged'] || $effect['added'] !== array_fill(0, 7, 0) || $effect['request'] !== 'POST '.$request
            || $effect['enabled'] !== !str_starts_with($request, 'status ')) {
            throw new RuntimeException('Unexpected inventory effects for '.$profile.' '.$request);
        }
    }
}
checkAssistantReconciliations($company);
echo json_encode(array_replace($before, ['verified_approvals' => 51, 'posted_returns' => 2,
    'stock_openings' => 1, 'verified_movements' => 9]), JSON_THROW_ON_ERROR);
