<?php

declare(strict_types=1);

require __DIR__.'/boot.php';

// Laravel console exception rendering must never turn a failed proof into exit 0.
set_exception_handler(static function (Throwable $error): never {
    fwrite(STDERR, "Paired verification failed (".get_class($error).").\n");
    exit(1);
});
use App\Models\{
    Company,
    CompanyMobileSetting,
    CompanyUser,
    CustomerPayment,
    InventoryBalance,
    InventoryCostState,
    MobileEventReceipt,
    MobileShiftClosure,
    NativeCommandReceipt,
    PostingBatch,
    Product,
    SalesInvoice,
    StockMovement,
    TaxRate,
    User,
};
use App\Services\Accounting\{AccountingReconciliationService, Phase7ReconciliationService};
use App\Services\Inventory\InventoryReconciliationService;
use App\Services\Money\MoneyReconciliationService;
use App\Services\Purchasing\PayablesReconciliationService;
use App\Services\Sales\SalesReconciliationService;
use App\Support\Tenancy\{CompanyContext, CompanyScope};
use Brick\Math\{BigDecimal, RoundingMode};

$handoff = json_decode(file_get_contents(getenv('PAIRED_PRIVATE_DIR').'/handoff.json'), true, flags: JSON_THROW_ON_ERROR);

$assertExactDecimal = static function (string $expected6dp, ?string $actual, string $label): void {
    if ($actual === null) {
        throw new RuntimeException("Expected {$expected6dp} for {$label}, got null.");
    }
    $actualScaled = (string) BigDecimal::of($actual)->toScale(6, RoundingMode::UNNECESSARY);
    if ($actualScaled !== $expected6dp || !BigDecimal::of($actual)->isEqualTo($expected6dp)) {
        throw new RuntimeException("Expected {$expected6dp} for {$label}, got {$actual}.");
    }
};

$computeExpectedLine = static function (string $qty, string $unitPrice, string $taxMode, ?string $taxRate, int $minorUnits): array {
    $subtotal = BigDecimal::of($qty)->multipliedBy($unitPrice)->toScale($minorUnits, RoundingMode::HALF_UP);
    $discount = BigDecimal::zero()->toScale($minorUnits, RoundingMode::UNNECESSARY);
    $netAfterDiscount = $subtotal->minus($discount);
    if ($taxMode === 'notax') {
        $tax = BigDecimal::zero()->toScale($minorUnits, RoundingMode::UNNECESSARY);
        $total = $netAfterDiscount;
    } else {
        $factor = BigDecimal::of((string) $taxRate)->dividedBy('100', 8, RoundingMode::HALF_UP);
        if ($taxMode === 'inclusive') {
            $actualNet = $netAfterDiscount->dividedBy(BigDecimal::one()->plus($factor), $minorUnits, RoundingMode::HALF_UP);
            $tax = $netAfterDiscount->minus($actualNet);
            $total = $actualNet->plus($tax);
        } elseif ($taxMode === 'exclusive') {
            $tax = $netAfterDiscount->multipliedBy($factor)->toScale($minorUnits, RoundingMode::HALF_UP);
            $total = $netAfterDiscount->plus($tax);
        } else {
            throw new RuntimeException("Unsupported tax mode [{$taxMode}].");
        }
    }

    return [
        'subtotal' => (string) $subtotal->toScale(6, RoundingMode::UNNECESSARY),
        'discount' => (string) $discount->toScale(6, RoundingMode::UNNECESSARY),
        'tax' => (string) $tax->toScale(6, RoundingMode::UNNECESSARY),
        'grand_total' => (string) $total->toScale(6, RoundingMode::UNNECESSARY),
        'payment' => (string) $total->toScale(6, RoundingMode::UNNECESSARY),
    ];
};

// Independently derived from fixture quantities and line specifications (zero test self-comparison).
$fixtureSpecs = [
    'ils_exclusive' => [
        'currency' => 'ILS',
        'minor_units' => 2,
        'expected_sales' => 7,
        'expected_rejected_online_receipts' => 3,
        'main_opening_stock' => '100.000000',
        'main_remaining_stock' => '92.750000',
        'low_opening_stock' => '1.000000',
        'low_remaining_stock' => '1.000000',
        'online_reject_opening_stock' => '1.000000',
        'online_reject_adjustment_stock' => '5.000000',
        'online_reject_adjustment_decrease_stock' => '-2.250000',
        'online_reject_remaining_stock' => '0.500000',
        'vectors' => [
            [
                'name' => 'ils_online_exclusive_1_5',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '1.500000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '15.000000',
                'discount' => '0.000000',
                'tax' => '2.400000',
                'grand_total' => '17.400000',
                'payment' => '17.400000',
            ],
            [
                'name' => 'ils_online_inclusive_1_25',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '1.250000',
                'unit_price' => '10.000000',
                'tax_mode' => 'inclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => true,
                'subtotal' => '12.500000',
                'discount' => '0.000000',
                'tax' => '1.720000',
                'grand_total' => '12.500000',
                'payment' => '12.500000',
            ],
            [
                'name' => 'ils_online_notax_0_75',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '0.750000',
                'unit_price' => '10.000000',
                'tax_mode' => 'notax',
                'tax_rate' => null,
                'tax_inclusive' => false,
                'subtotal' => '7.500000',
                'discount' => '0.000000',
                'tax' => '0.000000',
                'grand_total' => '7.500000',
                'payment' => '7.500000',
            ],
            [
                'name' => 'ils_offline_exclusive_1_5',
                'representation' => 'offline_sale_intake',
                'quantity' => '1.500000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '15.000000',
                'discount' => '0.000000',
                'tax' => '2.400000',
                'grand_total' => '17.400000',
                'payment' => '17.400000',
            ],
            [
                'name' => 'ils_offline_exclusive_2_25',
                'representation' => 'offline_sale_intake',
                'quantity' => '2.250000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '22.500000',
                'discount' => '0.000000',
                'tax' => '3.600000',
                'grand_total' => '26.100000',
                'payment' => '26.100000',
            ],
            [
                'name' => 'ils_online_exclusive_corrected_2_0',
                'product_role' => 'online_reject',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '2.000000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '20.000000',
                'discount' => '0.000000',
                'tax' => '3.200000',
                'grand_total' => '23.200000',
                'payment' => '23.200000',
            ],
            [
                'name' => 'ils_online_exclusive_draft_recovered_1_25',
                'product_role' => 'online_reject',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '1.250000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '12.500000',
                'discount' => '0.000000',
                'tax' => '2.000000',
                'grand_total' => '14.500000',
                'payment' => '14.500000',
            ],
        ],
        'rejected_online_vectors' => [
            [
                'name' => 'ils_online_rejected_overtender_2_0',
                'product_role' => 'online_reject',
                'quantity' => '2.000000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '20.000000',
                'discount' => '0.000000',
                'tax' => '3.200000',
                'grand_total' => '23.200000',
                'payment' => '23.200000',
                'conflict_code' => 'INSUFFICIENT_STOCK',
            ],
            [
                'name' => 'ils_online_rejected_old_conflict_10_0',
                'product_role' => 'online_reject',
                'quantity' => '10.000000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '100.000000',
                'discount' => '0.000000',
                'tax' => '16.000000',
                'grand_total' => '116.000000',
                'payment' => '116.000000',
                'conflict_code' => 'INSUFFICIENT_STOCK',
            ],
            [
                'name' => 'ils_online_rejected_revoked_device_8_0',
                'product_role' => 'online_reject',
                'quantity' => '8.000000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '80.000000',
                'discount' => '0.000000',
                'tax' => '12.800000',
                'grand_total' => '92.800000',
                'payment' => '92.800000',
                'conflict_code' => 'INSUFFICIENT_STOCK',
            ],
        ],
    ],
    'jod_inclusive' => [
        'currency' => 'JOD',
        'minor_units' => 3,
        'expected_sales' => 5,
        'expected_rejected_online_receipts' => 0,
        'main_opening_stock' => '100.000000',
        'main_remaining_stock' => '93.625000',
        'low_opening_stock' => null,
        'low_remaining_stock' => null,
        'online_reject_opening_stock' => null,
        'online_reject_adjustment_stock' => null,
        'online_reject_adjustment_decrease_stock' => null,
        'online_reject_remaining_stock' => null,
        'vectors' => [
            [
                'name' => 'jod_online_inclusive_1_375',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '1.375000',
                'unit_price' => '10.000000',
                'tax_mode' => 'inclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => true,
                'subtotal' => '13.750000',
                'discount' => '0.000000',
                'tax' => '1.897000',
                'grand_total' => '13.750000',
                'payment' => '13.750000',
            ],
            [
                'name' => 'jod_online_exclusive_1_125',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '1.125000',
                'unit_price' => '10.000000',
                'tax_mode' => 'exclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => false,
                'subtotal' => '11.250000',
                'discount' => '0.000000',
                'tax' => '1.800000',
                'grand_total' => '13.050000',
                'payment' => '13.050000',
            ],
            [
                'name' => 'jod_online_notax_0_375',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '0.375000',
                'unit_price' => '10.000000',
                'tax_mode' => 'notax',
                'tax_rate' => null,
                'tax_inclusive' => false,
                'subtotal' => '3.750000',
                'discount' => '0.000000',
                'tax' => '0.000000',
                'grand_total' => '3.750000',
                'payment' => '3.750000',
            ],
            [
                'name' => 'jod_offline_inclusive_1_375',
                'representation' => 'offline_sale_intake',
                'quantity' => '1.375000',
                'unit_price' => '10.000000',
                'tax_mode' => 'inclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => true,
                'subtotal' => '13.750000',
                'discount' => '0.000000',
                'tax' => '1.897000',
                'grand_total' => '13.750000',
                'payment' => '13.750000',
            ],
            [
                'name' => 'jod_offline_inclusive_2_125',
                'representation' => 'offline_sale_intake',
                'quantity' => '2.125000',
                'unit_price' => '10.000000',
                'tax_mode' => 'inclusive',
                'tax_rate' => '16.000000',
                'tax_inclusive' => true,
                'subtotal' => '21.250000',
                'discount' => '0.000000',
                'tax' => '2.931000',
                'grand_total' => '21.250000',
                'payment' => '21.250000',
            ],
        ],
        'rejected_online_vectors' => [],
    ],
    'ils_notax' => [
        'currency' => 'ILS',
        'minor_units' => 2,
        'expected_sales' => 3,
        'expected_rejected_online_receipts' => 0,
        'main_opening_stock' => '100.000000',
        'main_remaining_stock' => '94.750000',
        'low_opening_stock' => null,
        'low_remaining_stock' => null,
        'online_reject_opening_stock' => null,
        'online_reject_adjustment_stock' => null,
        'online_reject_adjustment_decrease_stock' => null,
        'online_reject_remaining_stock' => null,
        'vectors' => [
            [
                'name' => 'notax_registered_partial',
                'representation' => 'v2_online_sale_intent',
                'quantity' => '1.250000',
                'unit_price' => '10.000000',
                'tax_mode' => 'notax',
                'tax_rate' => null,
                'tax_inclusive' => false,
                'subtotal' => '12.500000',
                'discount' => '0.000000',
                'tax' => '0.000000',
                'grand_total' => '12.500000',
                'payment' => '4.370000',
                'remaining' => '8.130000',
            ],
            [
                'name' => 'notax_offline_1_5',
                'representation' => 'offline_sale_intake',
                'quantity' => '1.500000',
                'unit_price' => '10.000000',
                'tax_mode' => 'notax',
                'tax_rate' => null,
                'tax_inclusive' => false,
                'subtotal' => '15.000000',
                'discount' => '0.000000',
                'tax' => '0.000000',
                'grand_total' => '15.000000',
                'payment' => '15.000000',
            ],
            [
                'name' => 'notax_offline_2_5',
                'representation' => 'offline_sale_intake',
                'quantity' => '2.500000',
                'unit_price' => '10.000000',
                'tax_mode' => 'notax',
                'tax_rate' => null,
                'tax_inclusive' => false,
                'subtotal' => '25.000000',
                'discount' => '0.000000',
                'tax' => '0.000000',
                'grand_total' => '25.000000',
                'payment' => '25.000000',
            ],
        ],
        'rejected_online_vectors' => [],
    ],
];

// Self-check internal fixture derivation consistency before inspecting database state.
foreach ($fixtureSpecs as $specKey => $spec) {
    if (count($spec['vectors']) !== $spec['expected_sales']) {
        throw new RuntimeException("Fixture spec [{$specKey}] vector count mismatch.");
    }
    if (count($spec['rejected_online_vectors']) !== $spec['expected_rejected_online_receipts']) {
        throw new RuntimeException("Fixture spec [{$specKey}] rejected vector count mismatch.");
    }
    $mainSoldQty = BigDecimal::zero();
    $onlineRejectSoldQty = BigDecimal::zero();
    foreach ($spec['vectors'] as $vector) {
        $role = $vector['product_role'] ?? 'main';
        if ($role === 'online_reject') {
            $onlineRejectSoldQty = $onlineRejectSoldQty->plus($vector['quantity']);
        } else {
            $mainSoldQty = $mainSoldQty->plus($vector['quantity']);
        }
        $derived = $computeExpectedLine($vector['quantity'], $vector['unit_price'], $vector['tax_mode'], $vector['tax_rate'], $spec['minor_units']);
        if (isset($vector['remaining'])) {
            $derived['payment'] = (string) BigDecimal::of($derived['grand_total'])->minus($vector['remaining']);
        }
        foreach ($derived as $field => $val) {
            if ($val !== $vector[$field]) {
                throw new RuntimeException("Fixture spec [{$specKey}][{$vector['name']}] {$field} derivation mismatch.");
            }
        }
    }
    foreach ($spec['rejected_online_vectors'] as $rejVector) {
        $derived = $computeExpectedLine($rejVector['quantity'], $rejVector['unit_price'], $rejVector['tax_mode'], $rejVector['tax_rate'], $spec['minor_units']);
        foreach ($derived as $field => $val) {
            if ($val !== $rejVector[$field]) {
                throw new RuntimeException("Fixture spec [{$specKey}][{$rejVector['name']}] {$field} derivation mismatch.");
            }
        }
    }
    $expectedRemain = (string) BigDecimal::of($spec['main_opening_stock'])->minus($mainSoldQty)->toScale(6, RoundingMode::UNNECESSARY);
    if ($expectedRemain !== $spec['main_remaining_stock']) {
        throw new RuntimeException("Fixture spec [{$specKey}] remaining stock derivation mismatch: {$expectedRemain}.");
    }
    if ($spec['online_reject_remaining_stock'] !== null) {
        $expectedRejectRemain = (string) BigDecimal::of($spec['online_reject_opening_stock'])
            ->plus($spec['online_reject_adjustment_stock'])
            ->plus($spec['online_reject_adjustment_decrease_stock'] ?? '0.000000')
            ->minus($onlineRejectSoldQty)
            ->toScale(6, RoundingMode::UNNECESSARY);
        if ($expectedRejectRemain !== $spec['online_reject_remaining_stock']) {
            throw new RuntimeException("Fixture spec [{$specKey}] online reject remaining stock derivation mismatch: {$expectedRejectRemain}.");
        }
    }
}

$assertCompanyCountsAndRecon = static function (string $companyPublicId, int $expectedSales, int $expectedRejectedOnlineReceipts = 0): Company {
    $company = Company::where('public_id', $companyPublicId)->firstOrFail();
    $owner = User::findOrFail(CompanyUser::where('company_id', $company->id)->where('is_owner', true)->value('user_id'));
    app(CompanyContext::class)->setCompany($company, $owner);
    foreach ([SalesInvoice::class, CustomerPayment::class] as $model) {
        $actual = $model::where('company_id', $company->id)->count();
        if ($actual !== $expectedSales) {
            throw new RuntimeException("Expected {$expectedSales} rows of {$model} for {$companyPublicId}, got {$actual}.");
        }
    }
    $completedReceipts = MobileEventReceipt::where('company_id', $company->id)->where('status', 'completed')->count();
    $rejectedReceipts = MobileEventReceipt::where('company_id', $company->id)->where('status', 'rejected')->count();
    $totalReceipts = MobileEventReceipt::where('company_id', $company->id)->count();
    if ($completedReceipts !== $expectedSales || $rejectedReceipts !== $expectedRejectedOnlineReceipts || $totalReceipts !== ($expectedSales + $expectedRejectedOnlineReceipts)) {
        throw new RuntimeException("Unexpected MobileEventReceipt counts for {$companyPublicId}: completed={$completedReceipts}, rejected={$rejectedReceipts}, total={$totalReceipts}.");
    }
    $stockCount = StockMovement::where('company_id', $company->id)->where('movement_type', StockMovement::TYPE_SALE)->count();
    if ($stockCount !== $expectedSales) {
        throw new RuntimeException("Expected {$expectedSales} sale stock legs for {$companyPublicId}, got {$stockCount}.");
    }
    foreach ([
        AccountingReconciliationService::class,
        SalesReconciliationService::class,
        MoneyReconciliationService::class,
        Phase7ReconciliationService::class,
        PayablesReconciliationService::class,
    ] as $service) {
        if (!app($service)->reconcile($company)->isHealthy) {
            throw new RuntimeException("Reconciliation failed for {$companyPublicId}: {$service}");
        }
    }
    if (!app(InventoryReconciliationService::class)->auditCompany($company)->isHealthy) {
        throw new RuntimeException("Inventory reconciliation failed for {$companyPublicId}.");
    }
    return $company;
};

$assertBalancedPostingBatch = static function (Company $company, ?int $batchId, string $sourceType, int $sourceId, string $label): void {
    if ($batchId === null) {
        throw new RuntimeException("Missing posting_batch_id for {$label}.");
    }
    $batch = PostingBatch::where('company_id', $company->id)->where('id', $batchId)->with('lines')->firstOrFail();
    if ($batch->status !== PostingBatch::STATUS_POSTED || $batch->source_type !== $sourceType || (int) $batch->source_id !== $sourceId) {
        throw new RuntimeException("Invalid posting batch metadata for {$label}.");
    }
    if ($batch->lines->isEmpty()) {
        throw new RuntimeException("Posting batch [{$batch->id}] has no lines for {$label}.");
    }
    $debits = BigDecimal::zero();
    $credits = BigDecimal::zero();
    foreach ($batch->lines as $postingLine) {
        $debits = $debits->plus((string) $postingLine->debit_base);
        $credits = $credits->plus((string) $postingLine->credit_base);
    }
    if (!$debits->isPositive() || !$debits->isEqualTo($credits)) {
        throw new RuntimeException("Unbalanced posting batch [{$batch->id}] for {$label}: dr={$debits}, cr={$credits}.");
    }
};

$assertFixtureExactStockAndSnapshots = static function (Company $company, array $fixture, array $spec) use ($assertExactDecimal, $assertBalancedPostingBatch): void {
    $key = (string) $fixture['key'];
    $setting = CompanyMobileSetting::where('company_id', $company->id)->firstOrFail();
    $warehouseId = (int) $setting->default_warehouse_id;

    $mainProduct = Product::where('company_id', $company->id)
        ->where('public_id', (string) $fixture['product'])
        ->firstOrFail();

    $mainBalanceCount = InventoryBalance::where('company_id', $company->id)
        ->where('product_id', $mainProduct->id)
        ->count();
    if ($mainBalanceCount !== 1) {
        throw new RuntimeException("Expected 1 inventory balance row for main product in {$key}, got {$mainBalanceCount}.");
    }
    $mainBalance = InventoryBalance::where('company_id', $company->id)
        ->where('warehouse_id', $warehouseId)
        ->where('product_id', $mainProduct->id)
        ->firstOrFail();
    $assertExactDecimal($spec['main_remaining_stock'], (string) $mainBalance->quantity_base, "{$key}.main_inventory_balance");

    $mainCostState = InventoryCostState::where('company_id', $company->id)
        ->where('product_id', $mainProduct->id)
        ->firstOrFail();
    $assertExactDecimal($spec['main_remaining_stock'], (string) $mainCostState->quantity_base, "{$key}.main_inventory_cost_state");

    $mainMovements = StockMovement::where('company_id', $company->id)
        ->where('product_id', $mainProduct->id)
        ->orderBy('id')
        ->get();
    $openingCount = 0;
    $saleCount = 0;
    $netMovementQty = BigDecimal::zero();
    $saleDeltaQty = BigDecimal::zero();
    foreach ($mainMovements as $mv) {
        $netMovementQty = $netMovementQty->plus((string) $mv->quantity_delta_base);
        if ($mv->movement_type === StockMovement::TYPE_OPENING_BALANCE) {
            $openingCount++;
            $assertExactDecimal($spec['main_opening_stock'], (string) $mv->quantity_delta_base, "{$key}.main_opening_movement");
        } elseif ($mv->movement_type === StockMovement::TYPE_SALE) {
            $saleCount++;
            $saleDeltaQty = $saleDeltaQty->plus((string) $mv->quantity_delta_base);
        } else {
            throw new RuntimeException("Unexpected movement type [{$mv->movement_type}] in {$key}.");
        }
    }
    $mainExpectedSales = count(array_filter($spec['vectors'], static fn (array $v): bool => ($v['product_role'] ?? 'main') === 'main'));
    if ($openingCount !== 1 || $saleCount !== $mainExpectedSales) {
        throw new RuntimeException("Unexpected movement counts in {$key}: opening={$openingCount}, sale={$saleCount}.");
    }
    $assertExactDecimal($spec['main_remaining_stock'], (string) $netMovementQty->toScale(6, RoundingMode::UNNECESSARY), "{$key}.main_movement_sum");
    $expectedSoldDelta = (string) BigDecimal::of($spec['main_remaining_stock'])->minus($spec['main_opening_stock'])->toScale(6, RoundingMode::UNNECESSARY);
    $assertExactDecimal($expectedSoldDelta, (string) $saleDeltaQty->toScale(6, RoundingMode::UNNECESSARY), "{$key}.main_sale_delta_sum");

    $onlineRejectProduct = null;
    if ($spec['online_reject_remaining_stock'] !== null) {
        $rejectPublicId = $fixture['online_reject_product'] ?? null;
        if (!is_string($rejectPublicId) || $rejectPublicId === '') {
            throw new RuntimeException("Missing online_reject_product in handoff for {$key}.");
        }
        $onlineRejectProduct = Product::where('company_id', $company->id)
            ->where('public_id', $rejectPublicId)
            ->firstOrFail();
        $rejectBalanceCount = InventoryBalance::where('company_id', $company->id)
            ->where('product_id', $onlineRejectProduct->id)
            ->count();
        if ($rejectBalanceCount !== 1) {
            throw new RuntimeException("Expected 1 inventory balance row for online_reject product in {$key}, got {$rejectBalanceCount}.");
        }
        $rejectBalance = InventoryBalance::where('company_id', $company->id)
            ->where('warehouse_id', $warehouseId)
            ->where('product_id', $onlineRejectProduct->id)
            ->firstOrFail();
        $assertExactDecimal($spec['online_reject_remaining_stock'], (string) $rejectBalance->quantity_base, "{$key}.online_reject_inventory_balance");

        $rejectCostState = InventoryCostState::where('company_id', $company->id)
            ->where('product_id', $onlineRejectProduct->id)
            ->firstOrFail();
        $assertExactDecimal($spec['online_reject_remaining_stock'], (string) $rejectCostState->quantity_base, "{$key}.online_reject_inventory_cost_state");

        $rejectMovements = StockMovement::where('company_id', $company->id)
            ->where('product_id', $onlineRejectProduct->id)
            ->orderBy('id')
            ->get();
        $rejOpeningCount = 0;
        $rejAdjCount = 0;
        $rejAdjDecCount = 0;
        $rejSaleCount = 0;
        $rejNetQty = BigDecimal::zero();
        $rejSaleQty = BigDecimal::zero();
        foreach ($rejectMovements as $mv) {
            $rejNetQty = $rejNetQty->plus((string) $mv->quantity_delta_base);
            if ($mv->movement_type === StockMovement::TYPE_OPENING_BALANCE) {
                $rejOpeningCount++;
                $assertExactDecimal($spec['online_reject_opening_stock'], (string) $mv->quantity_delta_base, "{$key}.online_reject_opening");
            } elseif ($mv->movement_type === StockMovement::TYPE_ADJUSTMENT_INCREASE) {
                $rejAdjCount++;
                $assertExactDecimal($spec['online_reject_adjustment_stock'], (string) $mv->quantity_delta_base, "{$key}.online_reject_adjustment");
                $adjBatchId = PostingBatch::where('company_id', $company->id)
                    ->where('source_type', 'stock_adjustment')
                    ->where('source_id', $mv->id)
                    ->value('id');
                $assertBalancedPostingBatch($company, $adjBatchId !== null ? (int) $adjBatchId : null, 'stock_adjustment', (int) $mv->id, "{$key}.online_reject_adjustment");
            } elseif ($mv->movement_type === StockMovement::TYPE_ADJUSTMENT_DECREASE) {
                $rejAdjDecCount++;
                $assertExactDecimal($spec['online_reject_adjustment_decrease_stock'], (string) $mv->quantity_delta_base, "{$key}.online_reject_adjustment_decrease");
                $adjDecBatchId = PostingBatch::where('company_id', $company->id)
                    ->where('source_type', 'stock_adjustment')
                    ->where('source_id', $mv->id)
                    ->value('id');
                $assertBalancedPostingBatch($company, $adjDecBatchId !== null ? (int) $adjDecBatchId : null, 'stock_adjustment', (int) $mv->id, "{$key}.online_reject_adjustment_decrease");
            } elseif ($mv->movement_type === StockMovement::TYPE_SALE) {
                $rejSaleCount++;
                $rejSaleQty = $rejSaleQty->plus((string) $mv->quantity_delta_base);
            } else {
                throw new RuntimeException("Unexpected movement type [{$mv->movement_type}] on online_reject_product in {$key}.");
            }
        }
        $expectedRejSales = count(array_filter($spec['vectors'], static fn (array $v): bool => ($v['product_role'] ?? 'main') === 'online_reject'));
        $expectedRejAdjDec = $spec['online_reject_adjustment_decrease_stock'] !== null ? 1 : 0;
        if ($rejOpeningCount !== 1 || $rejAdjCount !== 1 || $rejAdjDecCount !== $expectedRejAdjDec || $rejSaleCount !== $expectedRejSales) {
            throw new RuntimeException("Unexpected online_reject movement counts in {$key}: opening={$rejOpeningCount}, adj_inc={$rejAdjCount}, adj_dec={$rejAdjDecCount}, sale={$rejSaleCount}.");
        }
        $assertExactDecimal($spec['online_reject_remaining_stock'], (string) $rejNetQty->toScale(6, RoundingMode::UNNECESSARY), "{$key}.online_reject_movement_sum");
    }

    if ($spec['low_remaining_stock'] !== null) {
        $lowPublicId = $fixture['low_stock_product'] ?? null;
        if (!is_string($lowPublicId) || $lowPublicId === '') {
            throw new RuntimeException("Missing low_stock_product in handoff for {$key}.");
        }
        $lowProduct = Product::where('company_id', $company->id)
            ->where('public_id', $lowPublicId)
            ->firstOrFail();
        $lowBalanceCount = InventoryBalance::where('company_id', $company->id)
            ->where('product_id', $lowProduct->id)
            ->count();
        if ($lowBalanceCount !== 1) {
            throw new RuntimeException("Expected 1 inventory balance row for low-stock product in {$key}, got {$lowBalanceCount}.");
        }
        $lowBalance = InventoryBalance::where('company_id', $company->id)
            ->where('warehouse_id', $warehouseId)
            ->where('product_id', $lowProduct->id)
            ->firstOrFail();
        $assertExactDecimal($spec['low_remaining_stock'], (string) $lowBalance->quantity_base, "{$key}.low_inventory_balance");

        $lowCostState = InventoryCostState::where('company_id', $company->id)
            ->where('product_id', $lowProduct->id)
            ->firstOrFail();
        $assertExactDecimal($spec['low_remaining_stock'], (string) $lowCostState->quantity_base, "{$key}.low_inventory_cost_state");

        $lowSaleCount = StockMovement::where('company_id', $company->id)
            ->where('product_id', $lowProduct->id)
            ->where('movement_type', StockMovement::TYPE_SALE)
            ->count();
        if ($lowSaleCount !== 0) {
            throw new RuntimeException("Expected 0 sale stock movements for low-stock product in {$key}, got {$lowSaleCount}.");
        }
        $lowMovements = StockMovement::where('company_id', $company->id)
            ->where('product_id', $lowProduct->id)
            ->get();
        if ($lowMovements->count() !== 1) {
            throw new RuntimeException("Expected 1 opening movement for low-stock product in {$key}, got {$lowMovements->count()}.");
        }
        $assertExactDecimal($spec['low_opening_stock'], (string) $lowMovements->first()->quantity_delta_base, "{$key}.low_opening_movement");
    }

    $taxExclusive = !empty($fixture['tax_exclusive'])
        ? TaxRate::where('company_id', $company->id)->where('public_id', (string) $fixture['tax_exclusive'])->firstOrFail()
        : null;
    $taxInclusive = !empty($fixture['tax_inclusive'])
        ? TaxRate::where('company_id', $company->id)->where('public_id', (string) $fixture['tax_inclusive'])->firstOrFail()
        : null;

    $receipts = MobileEventReceipt::where('company_id', $company->id)
        ->with(['salesInvoice.lines', 'customerPayment.allocations'])
        ->get();

    $matchedReceiptIds = [];
    $matchedInvoiceIds = [];
    $matchedPaymentIds = [];

    $sumSubtotal = BigDecimal::zero();
    $sumDiscount = BigDecimal::zero();
    $sumTax = BigDecimal::zero();
    $sumGrandTotal = BigDecimal::zero();
    $sumPayments = BigDecimal::zero();

    foreach ($spec['vectors'] as $vector) {
        $vLabel = "{$key}.{$vector['name']}";
        $productRole = $vector['product_role'] ?? 'main';
        $targetProduct = $productRole === 'online_reject' ? $onlineRejectProduct : $mainProduct;
        if ($targetProduct === null) {
            throw new RuntimeException("Missing target product [{$productRole}] for {$vLabel}.");
        }
        $sumSubtotal = $sumSubtotal->plus($vector['subtotal']);
        $sumDiscount = $sumDiscount->plus($vector['discount']);
        $sumTax = $sumTax->plus($vector['tax']);
        $sumGrandTotal = $sumGrandTotal->plus($vector['grand_total']);
        $sumPayments = $sumPayments->plus($vector['payment']);

        $candidates = $receipts->filter(function (MobileEventReceipt $receipt) use ($vector, $targetProduct): bool {
            if ($receipt->status !== 'completed' || $receipt->representation !== $vector['representation']) {
                return false;
            }
            $inv = $receipt->salesInvoice;
            if ($inv === null || $inv->lines->count() !== 1) {
                return false;
            }
            $line = $inv->lines->first();
            if ((int) $line->product_id !== (int) $targetProduct->id) {
                return false;
            }
            if (!BigDecimal::of((string) $line->quantity)->isEqualTo($vector['quantity'])) {
                return false;
            }
            if ((bool) $line->tax_inclusive !== $vector['tax_inclusive']) {
                return false;
            }
            if ($vector['tax_rate'] === null) {
                return $line->tax_rate_snapshot === null;
            }

            return $line->tax_rate_snapshot !== null && BigDecimal::of((string) $line->tax_rate_snapshot)->isEqualTo($vector['tax_rate']);
        })->values();

        if ($candidates->count() !== 1) {
            throw new RuntimeException("Expected 1 canonical receipt for {$vLabel}, got {$candidates->count()}.");
        }

        /** @var MobileEventReceipt $receipt */
        $receipt = $candidates->first();
        /** @var SalesInvoice $invoice */
        $invoice = $receipt->salesInvoice;
        /** @var CustomerPayment|null $payment */
        $payment = $receipt->customerPayment;
        if ($payment === null) {
            throw new RuntimeException("Missing customer payment for {$vLabel}.");
        }

        $matchedReceiptIds[] = (int) $receipt->id;
        $matchedInvoiceIds[] = (int) $invoice->id;
        $matchedPaymentIds[] = (int) $payment->id;

        // 1. Canonical MobileEventReceipt stored snapshots (submitted bytes & terminal result)
        $submitted = json_decode((string) $receipt->original_canonical_bytes, true, flags: JSON_THROW_ON_ERROR);
        if (!is_array($submitted) || ($submitted['currency'] ?? null) !== $spec['currency']
            || !is_array($submitted['lines'] ?? null) || count($submitted['lines']) !== 1) {
            throw new RuntimeException("Invalid original_canonical_bytes structure for {$vLabel}.");
        }
        $subLine = $submitted['lines'][0];
        $assertExactDecimal($vector['quantity'], (string) ($subLine['quantity'] ?? ''), "{$vLabel}.submitted.quantity");
        $assertExactDecimal($vector['unit_price'], (string) ($subLine['unit_price'] ?? ''), "{$vLabel}.submitted.unit_price");
        if ((bool) ($subLine['tax_inclusive'] ?? null) !== $vector['tax_inclusive']) {
            throw new RuntimeException("Submitted tax_inclusive mismatch for {$vLabel}.");
        }
        $assertExactDecimal($vector['tax_rate'] ?? '0.000000', (string) ($subLine['tax_rate'] ?? ''), "{$vLabel}.submitted.tax_rate");
        $submittedPay = $vector['representation'] === 'offline_sale_intake'
            ? ($submitted['payment']['amount_settled'] ?? null)
            : ($submitted['payment']['amount'] ?? null);
        $assertExactDecimal($vector['payment'], is_string($submittedPay) ? $submittedPay : null, "{$vLabel}.submitted.payment");

        $terminal = $receipt->terminal_canonical_result;
        if (!is_array($terminal) || ($terminal['status'] ?? null) !== 'posted'
            || ($terminal['invoice_id'] ?? null) !== $invoice->public_id
            || ($terminal['payment_id'] ?? null) !== $payment->public_id
            || ($terminal['currency'] ?? null) !== $spec['currency']
            || (int) ($terminal['lines_count'] ?? 0) !== 1) {
            throw new RuntimeException("Invalid terminal_canonical_result snapshot for {$vLabel}.");
        }
        $assertExactDecimal($vector['grand_total'], isset($terminal['grand_total']) ? (string) $terminal['grand_total'] : null, "{$vLabel}.terminal.grand_total");
        $assertExactDecimal($vector['payment'], isset($terminal['amount_paid']) ? (string) $terminal['amount_paid'] : null, "{$vLabel}.terminal.amount_paid");
        $assertExactDecimal('0.000000', isset($terminal['change_returned']) ? (string) $terminal['change_returned'] : null, "{$vLabel}.terminal.change_returned");

        // 2. Canonical SalesInvoice header totals & stored identity snapshots
        if ($invoice->status !== SalesInvoice::STATUS_POSTED || trim((string) $invoice->invoice_number) === '') {
            throw new RuntimeException("Invoice not canonically posted for {$vLabel}.");
        }
        if ($invoice->currency_code !== $spec['currency'] || (int) $invoice->currency_minor_units !== $spec['minor_units']
            || !BigDecimal::of((string) $invoice->exchange_rate)->isEqualTo('1')) {
            throw new RuntimeException("Invoice currency/minor-units/FX mismatch for {$vLabel}.");
        }
        $partial = isset($vector['remaining']);
        $customerEn = $partial ? 'Synthetic registered customer' : 'Synthetic walk in';
        $customerAr = $partial ? 'عميل مسجل' : 'نقدي';
        if (!is_array($invoice->customer_snapshot) || ($invoice->customer_snapshot['name_ar'] ?? null) !== $customerAr
            || ($invoice->customer_snapshot['name_en'] ?? null) !== $customerEn) {
            throw new RuntimeException("Invalid invoice customer_snapshot for {$vLabel}.");
        }
        if (!is_array($invoice->company_snapshot) || ($invoice->company_snapshot['name_ar'] ?? null) !== 'اختبار'
            || ($invoice->company_snapshot['name_en'] ?? null) !== 'Synthetic paired fixture '.$key) {
            throw new RuntimeException("Invalid invoice company_snapshot for {$vLabel}.");
        }
        $assertExactDecimal($vector['subtotal'], (string) $invoice->subtotal_currency, "{$vLabel}.invoice.subtotal_currency");
        $assertExactDecimal($vector['discount'], (string) $invoice->discount_total_currency, "{$vLabel}.invoice.discount_total_currency");
        $assertExactDecimal($vector['tax'], (string) $invoice->tax_total_currency, "{$vLabel}.invoice.tax_total_currency");
        $assertExactDecimal($vector['grand_total'], (string) $invoice->grand_total_currency, "{$vLabel}.invoice.grand_total_currency");
        $assertExactDecimal($vector['subtotal'], (string) $invoice->subtotal_base, "{$vLabel}.invoice.subtotal_base");
        $assertExactDecimal($vector['discount'], (string) $invoice->discount_total_base, "{$vLabel}.invoice.discount_total_base");
        $assertExactDecimal($vector['tax'], (string) $invoice->tax_total_base, "{$vLabel}.invoice.tax_total_base");
        $assertExactDecimal($vector['grand_total'], (string) $invoice->grand_total_base, "{$vLabel}.invoice.grand_total_base");
        $assertBalancedPostingBatch($company, $invoice->posting_batch_id, 'sales_invoice', (int) $invoice->id, "{$vLabel}.invoice");

        // 3. Canonical SalesInvoiceLine totals, tax snapshot, provenance snapshot & linked stock movement
        $line = $invoice->lines->first();
        $expectedTaxId = match ($vector['tax_mode']) {
            'exclusive' => $taxExclusive?->id,
            'inclusive' => $taxInclusive?->id,
            default => null,
        };
        if ((int) $line->company_id !== (int) $company->id || $line->tax_rate_id !== $expectedTaxId) {
            throw new RuntimeException("Invoice line tax_rate_id/company mismatch for {$vLabel}.");
        }
        if ($vector['tax_rate'] === null) {
            if ($line->tax_rate_snapshot !== null) {
                throw new RuntimeException("Expected null tax_rate_snapshot for {$vLabel}.");
            }
        } else {
            $assertExactDecimal($vector['tax_rate'], $line->tax_rate_snapshot, "{$vLabel}.line.tax_rate_snapshot");
        }
        if ($line->product_sku !== $targetProduct->sku || $line->product_name_ar !== 'اختبار'
            || $line->product_name_en !== $targetProduct->name_en || $line->unit_name_ar !== 'قطعة' || $line->unit_name_en !== 'Piece') {
            throw new RuntimeException("Invalid line product/unit snapshot for {$vLabel}.");
        }
        $assertExactDecimal($vector['quantity'], (string) $line->quantity, "{$vLabel}.line.quantity");
        $assertExactDecimal($vector['quantity'], (string) $line->quantity_base, "{$vLabel}.line.quantity_base");
        $assertExactDecimal('1.000000', (string) $line->unit_conversion_ratio, "{$vLabel}.line.unit_conversion_ratio");
        $assertExactDecimal($vector['unit_price'], (string) $line->unit_price, "{$vLabel}.line.unit_price");
        $assertExactDecimal($vector['subtotal'], (string) $line->line_subtotal, "{$vLabel}.line.line_subtotal");
        $assertExactDecimal($vector['discount'], (string) $line->line_discount, "{$vLabel}.line.line_discount");
        $assertExactDecimal($vector['tax'], (string) $line->line_tax, "{$vLabel}.line.line_tax");
        $assertExactDecimal($vector['grand_total'], (string) $line->line_total, "{$vLabel}.line.line_total");
        $assertExactDecimal($vector['subtotal'], (string) $line->line_subtotal_base, "{$vLabel}.line.line_subtotal_base");
        $assertExactDecimal($vector['discount'], (string) $line->line_discount_base, "{$vLabel}.line.line_discount_base");
        $assertExactDecimal($vector['tax'], (string) $line->line_tax_base, "{$vLabel}.line.line_tax_base");
        $assertExactDecimal($vector['grand_total'], (string) $line->line_total_base, "{$vLabel}.line.line_total_base");

        $movement = StockMovement::where('company_id', $company->id)->where('id', $line->stock_movement_id)->firstOrFail();
        if ((int) $movement->product_id !== (int) $targetProduct->id || $movement->movement_type !== StockMovement::TYPE_SALE
            || $movement->source_type !== 'sales_invoice' || (int) $movement->source_id !== (int) $invoice->id) {
            throw new RuntimeException("Invalid stock movement link for {$vLabel}.");
        }
        $assertExactDecimal('-'.$vector['quantity'], (string) $movement->quantity_delta_base, "{$vLabel}.stock_movement");

        // 4. Canonical CustomerPayment, allocation, and stored snapshots
        if ($payment->is_reversed || trim((string) $payment->payment_number) === ''
            || $payment->currency_code !== $spec['currency'] || !BigDecimal::of((string) $payment->exchange_rate)->isEqualTo('1')) {
            throw new RuntimeException("Invalid posted payment metadata for {$vLabel}.");
        }
        if (!is_array($payment->company_snapshot) || ($payment->company_snapshot['name_en'] ?? null) !== 'Synthetic paired fixture '.$key
            || !is_array($payment->customer_snapshot) || ($payment->customer_snapshot['name_en'] ?? null) !== $customerEn
            || !is_array($payment->money_account_snapshot) || ($payment->money_account_snapshot === [])) {
            throw new RuntimeException("Invalid payment stored snapshots for {$vLabel}.");
        }
        $assertExactDecimal($vector['payment'], (string) $payment->amount, "{$vLabel}.payment.amount");
        $assertExactDecimal($vector['payment'], (string) $payment->amount_base, "{$vLabel}.payment.amount_base");
        if ($payment->allocations->count() !== 1) {
            throw new RuntimeException("Expected 1 payment allocation for {$vLabel}, got {$payment->allocations->count()}.");
        }
        $allocation = $payment->allocations->first();
        if ((int) $allocation->sales_invoice_id !== (int) $invoice->id) {
            throw new RuntimeException("Payment allocation target invoice mismatch for {$vLabel}.");
        }
        $assertExactDecimal($vector['payment'], (string) $allocation->allocated_amount, "{$vLabel}.allocation.allocated_amount");
        $assertExactDecimal($vector['payment'], (string) $allocation->payment_currency_amount, "{$vLabel}.allocation.payment_currency_amount");
        $assertBalancedPostingBatch($company, $payment->posting_batch_id, 'customer_payment', (int) $payment->id, "{$vLabel}.payment");
        if ($partial) {
            $customer = App\Models\Customer::where('company_id', $company->id)
                ->where('public_id', $fixture['registered_customer'])->where('status', 'active')->sole();
            $cash = App\Models\MoneyAccount::where('company_id', $company->id)
                ->where('account_type', App\Models\MoneyAccount::TYPE_CASH)
                ->where('id', $setting->approved_cash_account_id)->sole();
            if ((int) $customer->id === (int) $setting->walk_in_customer_id
                || (int) $invoice->customer_id !== (int) $customer->id
                || (int) $payment->customer_id !== (int) $customer->id
                || (int) $payment->money_account_id !== (int) $cash->id
                || $payment->payment_method !== 'cash'
                || ($submitted['client_event_id'] ?? null) !== $receipt->client_event_id
                || ($submitted['customer_id'] ?? null) !== $customer->public_id
                || ($submitted['payment']['settlement_mode'] ?? null) !== 'partial'
                || ($submitted['payment']['payment_method'] ?? null) !== 'cash'
                || ($submitted['payment']['cash_account_id'] ?? null) !== $cash->public_id) {
                throw new RuntimeException("Invalid registered partial cash identity or terms for {$vLabel}.");
            }
            $assertExactDecimal($vector['payment'], $allocation->base_amount_applied_to_receivable, "{$vLabel}.relief");
            $balance = app(App\Domain\Sales\Queries\CustomerBalanceQuery::class)
                ->execute([$customer->id])[$customer->id][$spec['currency']];
            $assertExactDecimal($vector['grand_total'], $balance['invoiced'], "{$vLabel}.invoiced");
            $assertExactDecimal($vector['remaining'], $balance['outstanding'], "{$vLabel}.outstanding");
            $ar = App\Models\LedgerAccount::where('company_id', $company->id)
                ->where('system_key', 'accounts_receivable')->sole();
            foreach ([
                [$invoice->posting_batch_id, $ar->id, $vector['grand_total'], '0.000000'],
                [$payment->posting_batch_id, $ar->id, '0.000000', $vector['payment']],
                [$payment->posting_batch_id, $cash->ledger_account_id, $vector['payment'], '0.000000'],
            ] as [$batchId, $accountId, $debit, $credit]) {
                $leg = App\Models\PostingLine::where('company_id', $company->id)
                    ->where('posting_batch_id', $batchId)->where('ledger_account_id', $accountId)->sole();
                $assertExactDecimal($debit, $leg->debit_base, "{$vLabel}.{$accountId}.debit");
                $assertExactDecimal($credit, $leg->credit_base, "{$vLabel}.{$accountId}.credit");
            }
        }
    }

    if (count(array_unique($matchedReceiptIds)) !== $spec['expected_sales']
        || count(array_unique($matchedInvoiceIds)) !== $spec['expected_sales']
        || count(array_unique($matchedPaymentIds)) !== $spec['expected_sales']) {
        throw new RuntimeException("Vector matching did not cover all distinct receipts/invoices/payments for {$key}.");
    }

    $matchedRejectedReceiptIds = [];
    foreach ($spec['rejected_online_vectors'] as $rejVector) {
        $rLabel = "{$key}.{$rejVector['name']}";
        $targetProduct = ($rejVector['product_role'] ?? 'main') === 'online_reject' ? $onlineRejectProduct : $mainProduct;
        if ($targetProduct === null) {
            throw new RuntimeException("Missing target product for rejected vector {$rLabel}.");
        }
        $rejCandidates = $receipts->filter(function (MobileEventReceipt $receipt) use ($rejVector, $targetProduct, $spec): bool {
            if ($receipt->status !== 'rejected' || $receipt->representation !== 'v2_online_sale_intent') {
                return false;
            }
            $submitted = json_decode((string) $receipt->original_canonical_bytes, true, flags: JSON_THROW_ON_ERROR);
            if (!is_array($submitted) || ($submitted['currency'] ?? null) !== $spec['currency']
                || !is_array($submitted['lines'] ?? null) || count($submitted['lines']) !== 1) {
                return false;
            }
            $subLine = $submitted['lines'][0];
            if (($subLine['product_id'] ?? null) !== (string) $targetProduct->public_id) {
                return false;
            }

            return BigDecimal::of((string) ($subLine['quantity'] ?? '0'))->isEqualTo($rejVector['quantity']);
        })->values();
        if ($rejCandidates->count() !== 1) {
            throw new RuntimeException("Expected 1 rejected receipt for {$rLabel}, got {$rejCandidates->count()}.");
        }
        /** @var MobileEventReceipt $rejReceipt */
        $rejReceipt = $rejCandidates->first();
        if ($rejReceipt->sales_invoice_id !== null || $rejReceipt->sales_invoice_public_id !== null
            || $rejReceipt->customer_payment_id !== null || $rejReceipt->customer_payment_public_id !== null
            || $rejReceipt->command_receipt_id !== null
            || $rejReceipt->salesInvoice !== null || $rejReceipt->customerPayment !== null) {
            throw new RuntimeException("Rejected receipt [{$rLabel}] leaked non-null financial/command references.");
        }
        $submitted = json_decode((string) $rejReceipt->original_canonical_bytes, true, flags: JSON_THROW_ON_ERROR);
        $subLine = $submitted['lines'][0];
        $assertExactDecimal($rejVector['quantity'], (string) ($subLine['quantity'] ?? ''), "{$rLabel}.submitted.quantity");
        $assertExactDecimal($rejVector['unit_price'], (string) ($subLine['unit_price'] ?? ''), "{$rLabel}.submitted.unit_price");
        if ((bool) ($subLine['tax_inclusive'] ?? null) !== $rejVector['tax_inclusive']) {
            throw new RuntimeException("Rejected submitted tax_inclusive mismatch for {$rLabel}.");
        }
        $assertExactDecimal($rejVector['tax_rate'] ?? '0.000000', (string) ($subLine['tax_rate'] ?? ''), "{$rLabel}.submitted.tax_rate");
        $assertExactDecimal($rejVector['payment'], is_string($submitted['payment']['amount'] ?? null) ? $submitted['payment']['amount'] : null, "{$rLabel}.submitted.payment");

        $terminal = $rejReceipt->terminal_canonical_result;
        if (!is_array($terminal)
            || ($terminal['status'] ?? null) !== 'rejected'
            || ($terminal['resolution_status'] ?? null) !== 'rejected'
            || ($terminal['conflict_code'] ?? null) !== $rejVector['conflict_code']
            || !is_string($terminal['conflict_reason'] ?? null) || trim((string) $terminal['conflict_reason']) === ''
            || !is_string($terminal['parked_at'] ?? null) || trim((string) $terminal['parked_at']) === ''
            || ($terminal['invoice_id'] ?? null) !== null
            || ($terminal['payment_id'] ?? null) !== null) {
            throw new RuntimeException("Invalid terminal_canonical_result on rejected receipt [{$rLabel}].");
        }
        $matchedRejectedReceiptIds[] = (int) $rejReceipt->id;
    }
    if (count(array_unique($matchedRejectedReceiptIds)) !== $spec['expected_rejected_online_receipts']) {
        throw new RuntimeException("Rejected vector matching did not cover all rejected receipts for {$key}.");
    }

    // Verify company-wide posted sums reconcile exactly with expected vector aggregates.
    $actualSubtotalSum = BigDecimal::zero();
    $actualDiscountSum = BigDecimal::zero();
    $actualTaxSum = BigDecimal::zero();
    $actualGrandTotalSum = BigDecimal::zero();
    foreach (SalesInvoice::where('company_id', $company->id)->get() as $inv) {
        $actualSubtotalSum = $actualSubtotalSum->plus((string) $inv->subtotal_currency);
        $actualDiscountSum = $actualDiscountSum->plus((string) $inv->discount_total_currency);
        $actualTaxSum = $actualTaxSum->plus((string) $inv->tax_total_currency);
        $actualGrandTotalSum = $actualGrandTotalSum->plus((string) $inv->grand_total_currency);
    }
    $actualPaymentSum = BigDecimal::zero();
    foreach (CustomerPayment::where('company_id', $company->id)->get() as $pay) {
        $actualPaymentSum = $actualPaymentSum->plus((string) $pay->amount);
    }
    $assertExactDecimal((string) $sumSubtotal->toScale(6, RoundingMode::UNNECESSARY), (string) $actualSubtotalSum->toScale(6, RoundingMode::UNNECESSARY), "{$key}.aggregate.subtotal");
    $assertExactDecimal((string) $sumDiscount->toScale(6, RoundingMode::UNNECESSARY), (string) $actualDiscountSum->toScale(6, RoundingMode::UNNECESSARY), "{$key}.aggregate.discount");
    $assertExactDecimal((string) $sumTax->toScale(6, RoundingMode::UNNECESSARY), (string) $actualTaxSum->toScale(6, RoundingMode::UNNECESSARY), "{$key}.aggregate.tax");
    $assertExactDecimal((string) $sumGrandTotal->toScale(6, RoundingMode::UNNECESSARY), (string) $actualGrandTotalSum->toScale(6, RoundingMode::UNNECESSARY), "{$key}.aggregate.grand_total");
    $assertExactDecimal((string) $sumPayments->toScale(6, RoundingMode::UNNECESSARY), (string) $actualPaymentSum->toScale(6, RoundingMode::UNNECESSARY), "{$key}.aggregate.payment");
};

CompanyScope::executeWithoutScope(function () use ($handoff, $fixtureSpecs, $assertCompanyCountsAndRecon, $assertFixtureExactStockAndSnapshots, $assertExactDecimal): void {
    $proof = file_get_contents(getenv('PAIRED_PRIVATE_DIR').'/purchase-proof');
    $db = Illuminate\Support\Facades\DB::class;
    if (! preg_match('/\A([a-f0-9]{64}) \1\n([a-f0-9]{64}) \2\n\z/', (string) $proof)
        || $db::table('purchases')->count() !== 2 || $db::table('purchase_lines')->count() !== 2
        || $db::table('vendor_payments')->count() !== 1 || $db::table('vendor_payment_allocations')->count() !== 1
        || $db::table('stock_movements')->where('movement_type', StockMovement::TYPE_PURCHASE)->count() !== 2) {
        throw new RuntimeException('Missing or non-unique read-only purchase recovery proof.');
    }
    $seenKeys = [];
    $summary = ['fixtures' => [], 'reconciliations' => [
        'AccountingReconciliationService',
        'SalesReconciliationService',
        'MoneyReconciliationService',
        'Phase7ReconciliationService',
        'PayablesReconciliationService',
        'InventoryReconciliationService',
    ]];
    foreach ($handoff['fixtures'] as $fixture) {
        $key = (string) ($fixture['key'] ?? '');
        if (!isset($fixtureSpecs[$key])) {
            throw new RuntimeException("Unexpected fixture key [{$key}] in handoff.");
        }
        $seenKeys[] = $key;
        $spec = $fixtureSpecs[$key];
        if ((int) $fixture['expected_sales'] !== $spec['expected_sales']
            || (int) ($fixture['expected_rejected_online_receipts'] ?? -1) !== $spec['expected_rejected_online_receipts']
            || (string) $fixture['currency'] !== $spec['currency']) {
            throw new RuntimeException("Handoff fixture metadata mismatch for [{$key}].");
        }
        $company = $assertCompanyCountsAndRecon((string) $fixture['company'], $spec['expected_sales'], $spec['expected_rejected_online_receipts']);
        $assertFixtureExactStockAndSnapshots($company, $fixture, $spec);
        if ($key === 'ils_notax') {
            $summary['registered_partial_cash'] = [
                'currency' => 'ILS', 'total' => '12.500000', 'paid' => '4.370000', 'remaining' => '8.130000',
            ];
        }
        if (isset($fixture['purchase_product'])) {
            $android = json_decode(file_get_contents(getenv('PAIRED_PRIVATE_DIR').'/product-android.json'), true, flags: JSON_THROW_ON_ERROR);
            $actor = User::where('public_id', $android['actor'])->sole();
            $unit = $db::table('units')->where('company_id', $company->id)->where('code', 'piece')->sole();
            $receipts = NativeCommandReceipt::where('command_type', 'product_create')->get();
            $products = Product::withTrashed()->where('company_id', $company->id)->whereNotIn('public_id', [
                $fixture['product'], $fixture['low_stock_product'], $fixture['online_reject_product'],
                $fixture['purchase_product'], $fixture['paid_purchase_product'],
            ])->get();
            if ($receipts->count() !== 3 || $products->count() !== 2
                || count(array_unique([$android['original_key'], $android['rejected_key'], $android['corrected_key']])) !== 3) {
                throw new RuntimeException('Expected three distinct product intents and exactly two new products.');
            }
            $receiptFor = static function (string $idempotencyKey, array $payload) use ($receipts, $company, $actor, $handoff): NativeCommandReceipt {
                $receipt = $receipts->sole(fn ($row) => $row->idempotency_key === $idempotencyKey);
                $hash = hash('sha256', json_encode($payload, JSON_THROW_ON_ERROR));
                $stored = $receipt->payload;
                ksort($stored);
                ksort($payload);
                if ((int) $receipt->company_id !== (int) $company->id || (int) $receipt->actor_id !== (int) $actor->id
                    || $receipt->device_id !== $handoff['manager_device'] || $stored !== $payload || $receipt->request_hash !== $hash) {
                    throw new RuntimeException('Unexpected product receipt scope or intent.');
                }
                return $receipt;
            };

            // Rejection binds the exact UTF-8 request bytes. Completed commands bind normalized input.
            $duplicate = ['barcode' => '000417279', 'base_unit_id' => $unit->public_id, 'name_ar' => 'صنف تجربة',
                'name_en' => 'Paired duplicate barcode', 'price_ils' => '12.35'];
            $digest = hash('sha256', json_encode($duplicate, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR));
            $rejected = $receiptFor($android['rejected_key'], ['request_sha256' => $digest]);
            $rejectionProof = ['version' => 'v1', 'command_type' => 'product_create', 'status' => 'rejected',
                'company_id' => $company->public_id, 'idempotency_key' => $android['rejected_key'], 'request_sha256' => $digest];
            $snapshot = $rejected->response_snapshot;
            ksort($snapshot);
            ksort($rejectionProof);
            if ($rejected->status !== 'rejected' || $rejected->entity_type !== null || $rejected->entity_id !== null
                || $rejected->entity_public_id !== null || $snapshot !== $rejectionProof) {
                throw new RuntimeException('Duplicate barcode rejection has an entity or invalid recovery proof.');
            }

            foreach ([
                ['original', 'Paired catalog creation', $duplicate['barcode']],
                ['corrected', $duplicate['name_en'], '000417280'],
            ] as [$intent, $name, $code]) {
                $created = $receiptFor($android[$intent.'_key'], [
                    'name_ar' => $duplicate['name_ar'], 'name_en' => $name, 'sku' => null, 'barcode' => $code,
                    'base_unit_id' => $unit->public_id, 'default_sale_price_base' => '12.350000',
                ]);
                $newProduct = $products->sole(fn ($row) => $row->name_en === $name);
                $baseUnit = $db::table('product_units')->where('product_id', $newProduct->id)->sole();
                $barcode = $db::table('product_barcodes')->where('product_id', $newProduct->id)->sole();
                if ($created->status !== 'completed' || $created->entity_type !== 'product'
                    || (int) $created->entity_id !== (int) $newProduct->id || $created->entity_public_id !== $newProduct->public_id
                    || $newProduct->public_id !== $android[$intent.'_id'] || $newProduct->trashed()
                    || $newProduct->name_ar !== $duplicate['name_ar'] || (int) $newProduct->created_by !== (int) $actor->id
                    || $created->response_snapshot['id'] !== $newProduct->public_id
                    || $created->response_snapshot['sku'] !== $newProduct->sku
                    || ! in_array($created->response_snapshot['name'], [$newProduct->name_ar, $name], true)
                    || $created->response_snapshot['price_ils'] !== '12.35' || $created->response_snapshot['stock_count'] !== '0.0000'
                    || ! BigDecimal::of($newProduct->default_sale_price_base)->isEqualTo('12.35')
                    || (int) $newProduct->base_unit_id !== (int) $unit->id || (int) $baseUnit->unit_id !== (int) $unit->id
                    || (int) $baseUnit->company_id !== (int) $company->id || ! $baseUnit->is_base
                    || (int) $barcode->company_id !== (int) $company->id || ! $barcode->is_primary
                    || $barcode->barcode !== $code || (int) $barcode->unit_id !== (int) $unit->id
                    || $db::table('stock_movements')->where('product_id', $newProduct->id)->exists()
                    || $db::table('inventory_balances')->where('product_id', $newProduct->id)->exists()
                    || $db::table('inventory_cost_states')->where('product_id', $newProduct->id)->exists()) {
                    throw new RuntimeException("Unexpected {$intent} product receipt, unit, barcode or inventory.");
                }
            }
            $summary['catalog_create_replayed_once'] = true;
            $vendor = $db::table('vendors')->where('company_id', $company->id)->where('public_id', $fixture['purchase_vendor'])->sole();
            $cash = CompanyMobileSetting::where('company_id', $company->id)->sole()->approved_cash_account_id;

            // Match the lost reply, verification and fresh count to the two stored observations.
            $dir = getenv('PAIRED_PRIVATE_DIR');
            $shift = json_decode(file_get_contents($dir.'/shift-count-android.json'), true, flags: JSON_THROW_ON_ERROR);
            $proofs = file($dir.'/shift-count-proof', FILE_IGNORE_NEW_LINES);
            $rows = MobileShiftClosure::orderBy('id')->get();
            $drawer = $db::table('money_accounts')->where('company_id', $company->id)->where('id', $cash)->sole();
            if ($key !== 'ils_exclusive' || $rows->count() !== 2 || count($proofs) !== 3
                || $shift['company'] !== $company->public_id || $shift['cash_account'] !== $drawer->public_id
                || $shift['actor'] !== $handoff['manager_actor'] || $shift['actor'] !== $actor->public_id
                || $shift['device'] !== $handoff['manager_device']
                || $shift['first_key'] === $shift['second_key'] || $shift['first_id'] === $shift['second_id']) {
                throw new RuntimeException('Unexpected cash count scope, observations or attempts.');
            }
            foreach (['first', 'first', 'second'] as $i => $which) {
                $step = json_decode($proofs[$i], true, flags: JSON_THROW_ON_ERROR);
                $ids = $i < 2 ? [$shift['first_id']] : [$shift['first_id'], $shift['second_id']];
                if ($step['key'] !== $shift[$which.'_key'] || $step['ids'] !== $ids
                    || !preg_match('/\A[a-f0-9]{64}\z/', $step['before']) || $step['before'] !== $step['after']) {
                    throw new RuntimeException('Cash count retry, money or inventory effects mismatch.');
                }
            }
            foreach (['first' => '12.50', 'second' => '13.75'] as $which => $amount) {
                $row = $rows->shift();
                $day = $row->closed_at->copy()->setTimezone($company->timezone ?? config('app.timezone', 'UTC'))->toDateString();
                $expected = BigDecimal::of($row->expected_cash);
                if ((int) $row->company_id !== (int) $company->id || (int) $row->cash_account_id !== (int) $cash
                    || (int) $row->actor_id !== (int) $actor->id || $row->device_id !== $shift['device']
                    || $row->idempotency_key !== $shift[$which.'_key'] || $row->public_id !== $shift[$which.'_id']
                    || $row->shift_date->toDateString() !== $day || $day !== $shift['shift_date']
                    || $row->currency_code !== $spec['currency'] || $row->currency_minor_units !== $spec['minor_units']
                    || $row->notes !== 'Synthetic reviewed count'
                    || (string) $expected->toScale($spec['minor_units'], RoundingMode::HALF_UP) !== $shift['expected_cash']
                    || !BigDecimal::of($row->counted_cash)->isEqualTo($amount)
                    || !BigDecimal::of($amount)->minus($expected)->isEqualTo($row->variance)) {
                    throw new RuntimeException("Unexpected stored {$which} cash count.");
                }
            }

            foreach (['purchase_product', 'paid_purchase_product'] as $field) {
                $product = Product::where('company_id', $company->id)->where('public_id', $fixture[$field])->sole();
                $line = $db::table('purchase_lines')->where('product_id', $product->id)->sole();
                $bill = $db::table('purchases')->where('company_id', $company->id)->where('is_staged', true)
                    ->where('id', $line->purchase_id)->where('vendor_id', $vendor->id)->where('currency_code', $fixture['currency'])
                    ->whereNotNull('posted_at')->whereNotNull('posting_batch_id')->sole();
                $movement = StockMovement::where('company_id', $company->id)->where('product_id', $product->id)
                    ->where('movement_type', StockMovement::TYPE_PURCHASE)->sole();
                $transit = $db::table('warehouses')->where('company_id', $company->id)
                    ->where('id', $bill->warehouse_id)->where('is_transit', true)->sole();
                $balances = InventoryBalance::where('company_id', $company->id)->where('product_id', $product->id)->get();
                $inTransit = $balances->where('warehouse_id', $transit->id)->sole();
                $available = $balances->where('warehouse_id', '!=', $transit->id)->sole();
                if ((int) $movement->warehouse_id !== (int) $transit->id
                    || (int) $line->stock_movement_id !== (int) $movement->id
                    || ! BigDecimal::of($inTransit->quantity_base)->isEqualTo($field === 'paid_purchase_product' ? '0' : '1')
                    || ! BigDecimal::of($available->quantity_base)->isEqualTo($field === 'paid_purchase_product' ? '2' : '1')
                    || ! BigDecimal::of($movement->quantity_delta_base)->isEqualTo('1.000000')
                    || ! BigDecimal::of($bill->grand_total_currency)->isEqualTo('100.000000')) {
                    throw new RuntimeException('Unexpected staged purchase movement, transit balance, available stock or total.');
                }
                if ($field === 'paid_purchase_product') {
                    $events = array_map(static fn (string $row): array => json_decode($row, true, flags: JSON_THROW_ON_ERROR),
                        file(getenv('PAIRED_PRIVATE_DIR').'/grn-proof', FILE_IGNORE_NEW_LINES));
                    $notes = $db::table('goods_receipt_notes')->where('company_id', $company->id)
                        ->where('purchase_id', $bill->id)->where('status', 'posted')->orderBy('id')->get();
                    $physical = $db::table('warehouses')->where('company_id', $company->id)
                        ->where('id', $available->warehouse_id)->where('is_transit', false)->where('is_default', true)->sole();
                    $numbers = $db::table('document_sequences')->where('company_id', $company->id)
                        ->where('document_type', 'goods_receipt')->sum($db::raw('next_number - 1'));
                    if (array_column($events, 'status') !== [201, 200, 403, 201] || count($events) !== 4
                        || $notes->count() !== 2 || (int) $numbers !== 2
                        || $notes->pluck('idempotency_key')->unique()->count() !== 2
                        || $notes->pluck('inventory_operation_id')->unique()->count() !== 2
                        || $db::table('stock_movements')->where('product_id', $product->id)->count() !== 6) {
                        throw new RuntimeException('Unexpected GRN traffic, stock legs or numbering.');
                    }
                    $initial = $events[0]['initial'];
                    if (count($initial) !== 2 || (int) $initial[0]['warehouse_id'] !== (int) $transit->id
                        || (int) $initial[1]['warehouse_id'] !== (int) $physical->id) {
                        throw new RuntimeException('Missing staged paid purchase balances.');
                    }
                    $assertExactDecimal('1.000000', $initial[0]['quantity_base'], 'paid before GRN in transit');
                    $assertExactDecimal('1.000000', $initial[1]['quantity_base'], 'paid before GRN physical');
                    foreach ($events as $index => $event) {
                        $tenant = $index === 2 ? $handoff['foreign_company'] : $company->public_id;
                        $count = $index === 3 ? 2 : 1;
                        $stock = $event['balances'];
                        if ($event['path'] !== "/api/mobile/v1/companies/{$tenant}/purchases/{$bill->public_id}/grn"
                            || $event['key'] !== $notes[$count - 1]->idempotency_key
                            || ! preg_match('/^[a-f0-9]{64}$/D', $event['before'])
                            || ($event['before'] === $event['after']) !== in_array($index, [1, 2], true)
                            || ($index > 0 && $events[$index - 1]['after'] !== $event['before'])
                            || $event['financialBefore'] !== $events[0]['financialBefore']
                            || $event['financialAfter'] !== $events[0]['financialBefore']
                            || $event['headers'] !== $count || $event['lines'] !== $count || $event['legs'] !== 2 * $count
                            || count($stock) !== 2 || (int) $stock[0]['warehouse_id'] !== (int) $transit->id
                            || (int) $stock[1]['warehouse_id'] !== (int) $physical->id) {
                            throw new RuntimeException("GRN replay, authorization or posting mismatch at request {$index}.");
                        }
                        $assertExactDecimal($count === 1 ? '0.625000' : '0.000000', $stock[0]['quantity_base'], 'transit');
                        $assertExactDecimal($count === 1 ? '1.375000' : '2.000000', $stock[1]['quantity_base'], 'physical');
                    }
                    foreach ($notes as $index => $note) {
                        $qty = $index === 0 ? '0.375000' : '0.625000';
                        $snapshot = json_decode($note->response_snapshot, true, flags: JSON_THROW_ON_ERROR);
                        $issued = collect($snapshot['lines'])->sole();
                        if ($snapshot['id'] !== $note->public_id || $snapshot['purchase_id'] !== $bill->public_id
                            || $snapshot['receipt_date'] !== $note->receipt_date || $snapshot['grn_number'] !== $note->grn_number
                            || $note->notes !== ($index === 0 ? 'first delivery' : 'second delivery')
                            || (int) $note->warehouse_id !== (int) $physical->id
                            || $snapshot['overall_receiving_status'] !== ($index === 0 ? 'partial' : 'received')
                            || $issued['line_id'] !== $line->public_id || $issued['product_id'] !== $product->public_id
                            || $issued['previously_received_quantity'] !== ($index === 0 ? '0.000000' : '0.375000')
                            || $issued['remaining_quantity'] !== ($index === 0 ? '0.625000' : '0.000000')
                            || $issued['received_now'] !== $qty) {
                            throw new RuntimeException('Incorrect frozen GRN terms or quantities.');
                        }
                        $detail = $db::table('goods_receipt_note_lines')->where('company_id', $company->id)
                            ->where('goods_receipt_note_id', $note->id)->where('purchase_line_id', $line->id)
                            ->where('product_id', $product->id)->where('product_unit_id', $line->product_unit_id)->sole();
                        $assertExactDecimal($qty, $detail->quantity, 'document units');
                        $assertExactDecimal($qty, $detail->quantity_base, 'base units');
                        $db::table('inventory_operations')->where('company_id', $company->id)->where('id', $note->inventory_operation_id)
                            ->where('idempotency_key', 'grn_transfer_'.$note->idempotency_key)->sole();
                        foreach ([
                            [$detail->transfer_out_movement_id, StockMovement::TYPE_TRANSFER_OUT, $transit->id, '-'.$qty],
                            [$detail->transfer_in_movement_id, StockMovement::TYPE_TRANSFER_IN, $physical->id, $qty],
                        ] as [$id, $type, $warehouse, $delta]) {
                            $leg = $db::table('stock_movements')->where('company_id', $company->id)->where('id', $id)
                                ->where('inventory_operation_id', $note->inventory_operation_id)->where('product_id', $product->id)
                                ->where('warehouse_id', $warehouse)->where('movement_type', $type)->sole();
                            $assertExactDecimal($delta, $leg->quantity_delta_base, $type);
                        }
                    }
                    $summary['partial_grn_replayed_once'] = true;
                    $payment = $db::table('vendor_payments')->where('company_id', $company->id)->where('vendor_id', $vendor->id)
                        ->where('idempotency_key', $bill->idempotency_key.'-pay')->where('money_account_id', $cash)
                        ->where('payment_method', 'cash')->where('currency_code', $bill->currency_code)
                        ->whereNotNull('posted_at')->whereNotNull('posting_batch_id')->sole();
                    $allocation = $db::table('vendor_payment_allocations')->where('company_id', $company->id)
                        ->where('vendor_payment_id', $payment->id)->where('purchase_id', $bill->id)->whereNull('application_event_id')->sole();
                    $assertExactDecimal('25.000000', $payment->amount, 'payment');
                    $assertExactDecimal('25.000000', $allocation->allocated_amount, 'allocated');
                    $assertExactDecimal('25.000000', $allocation->payment_currency_amount, 'payment currency');
                }
            }
            $totals = app(App\Domain\Purchasing\Queries\VendorBalanceQuery::class)->execute([$vendor->id])[$vendor->id][$fixture['currency']];
            $assertExactDecimal('200.000000', $totals['purchased'], 'supplier purchases');
            $assertExactDecimal('25.000000', $totals['paid'], 'supplier paid');
            $assertExactDecimal('175.000000', $totals['balance'], 'supplier outstanding');
            $summary['legacy_paid_recovered'] = true;
            $summary['legacy_credit_recovered'] = true;
        }
        $summary['fixtures'][$key] = [
            'currency' => $spec['currency'],
            'sales_invoices' => $spec['expected_sales'],
            'customer_payments' => $spec['expected_sales'],
            'mobile_event_receipts_completed' => $spec['expected_sales'],
            'mobile_event_receipts_rejected' => $spec['expected_rejected_online_receipts'],
            'mobile_event_receipts' => $spec['expected_sales'] + $spec['expected_rejected_online_receipts'],
            'sale_stock_movements' => $spec['expected_sales'],
            'main_remaining_stock' => $spec['main_remaining_stock'],
            'low_remaining_stock' => $spec['low_remaining_stock'],
            'online_reject_remaining_stock' => $spec['online_reject_remaining_stock'],
            'six_reconciliations_healthy' => true,
        ];
    }
    sort($seenKeys);
    $expectedKeys = array_keys($fixtureSpecs);
    sort($expectedKeys);
    if ($seenKeys !== $expectedKeys) {
        throw new RuntimeException('Handoff fixture keys do not match expected specification set.');
    }

    if (empty($summary["legacy_credit_recovered"])) {
        throw new RuntimeException("Missing legacy credit fixture.");
    }
    $foreignCompany = $assertCompanyCountsAndRecon((string) $handoff['foreign_company'], 0);
    if (StockMovement::where('company_id', $foreignCompany->id)->count() !== 0
        || InventoryBalance::where('company_id', $foreignCompany->id)->count() !== 0
        || InventoryCostState::where('company_id', $foreignCompany->id)->count() !== 0) {
        throw new RuntimeException('Foreign company must have zero stock movements or inventory state.');
    }
    $summary['foreign_company'] = [
        'sales_invoices' => 0,
        'customer_payments' => 0,
        'mobile_event_receipts' => 0,
        'stock_movements' => 0,
        'inventory_balances' => 0,
        'inventory_cost_states' => 0,
        'six_reconciliations_healthy' => true,
    ];
    // In a new fixture, only committed sales and payments should consume either document sequence.
    $summary['numbering'] = [];
    foreach ($handoff['fixtures'] as $fixture) {
        $company = Company::query()->where('public_id', $fixture['company'])->sole();
        $summary['numbering'][$fixture['key']] = [];
        foreach (['sales_invoice', 'customer_payment'] as $type) {
            $consumed = (int) Illuminate\Support\Facades\DB::table('document_sequences')
                ->where('company_id', $company->id)->where('document_type', $type)
                ->sum(Illuminate\Support\Facades\DB::raw('next_number - 1'));
            if ($consumed !== (int) $fixture['expected_sales']) {
                throw new RuntimeException("Unexpected document sequence consumption for {$fixture['key']}, {$type}: {$consumed}");
            }
            $summary['numbering'][$fixture['key']][$type] = $consumed;
        }
    }
    if (empty($summary['catalog_create_replayed_once'])) {
        throw new RuntimeException('Missing product creation proof.');
    }
    if (empty($summary['partial_grn_replayed_once'])) {
        throw new RuntimeException('Missing partial GRN proof.');
    }
    $assertExactDecimal('1.375000', file_get_contents(getenv('PAIRED_PRIVATE_DIR').'/grn-android-stock'), 'Android available after partial GRN');
    fwrite(STDOUT, json_encode($summary, JSON_PRETTY_PRINT | JSON_THROW_ON_ERROR).PHP_EOL);
});
