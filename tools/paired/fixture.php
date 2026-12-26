<?php

declare(strict_types=1);

require_once __DIR__.'/source.php';

$root = realpath((string) getenv('PAIRED_BACKEND_ROOT'));
$rawSha = getenv('PAIRED_BACKEND_SHA');
$sha = $rawSha;
if (!$root || !is_string($sha) || preg_match('/\A[0-9a-f]{40}\z/', $sha) !== 1) {
    throw new RuntimeException('PAIRED_BACKEND_SHA must be an explicit 40-character lowercase git commit SHA.');
}
$head = pairedGitOutput($root, 'rev-parse HEAD');
if ($head !== $sha || pairedGitOutput($root, 'status --porcelain --untracked-files=no') !== '') {
    throw new RuntimeException('Backend source pin or tracked cleanliness mismatch in fixture setup.');
}

require __DIR__.'/boot.php';

// Laravel console exception rendering must never turn a failed proof into exit 0.
set_exception_handler(static function (Throwable $error): never {
    fwrite(STDERR, "Paired fixture failed (".get_class($error).").\n");
    exit(1);
});
use App\Actions\Company\CreateCompanyAction;
use App\Actions\Inventory\PostOpeningStockAction;
use App\Actions\Sales\SaveTaxRateAction;
use App\Domain\Inventory\ValueObjects\Quantity;
use App\Models\{User, Company, CompanyUser, CompanyMobileSetting, Warehouse, Unit, Product, MoneyAccount, LedgerAccount};
use App\Services\Inventory\ProductCatalogService;
use App\Services\Sales\CustomerCatalogService;
use App\Services\Tenancy\CompanyRoleService;
use App\Support\Tenancy\CompanyContext;
use Illuminate\Support\Facades\Hash;
use Illuminate\Support\Str;

$createStaff = static function (string $prefix): array {
    $password = bin2hex(random_bytes(24));
    $user = User::factory()->create([
        'email' => $prefix.'-'.bin2hex(random_bytes(8)).'@example.test',
        'password' => Hash::make($password),
    ]);
    return ['user' => $user, 'password' => $password];
};

$staffCreds = $createStaff('paired-staff');
$otherStaffCreds = $createStaff('paired-other');
$deviceStaffCreds = $createStaff('paired-device');
$managerCreds = $createStaff('paired-manager');
$staff = $staffCreds['user'];
$otherStaff = $otherStaffCreds['user'];
$deviceStaff = $deviceStaffCreds['user'];
$managerStaff = $managerCreds['user'];
$owner = User::factory()->create();
$foreignOwner = User::factory()->create();

$assignSalesMember = static function (Company $company, User $member): void {
    CompanyUser::create(['company_id' => $company->id, 'user_id' => $member->id, 'status' => 'active', 'is_owner' => false]);
    setPermissionsTeamId($company->id);
    $member->unsetRelation('roles')->unsetRelation('permissions')->assignRole('Sales');
    $member->givePermissionTo([
        'sales.invoice.create',
        'sales.invoice.post',
        'sales.invoice.view',
        'money.receipt.create',
        'money.receipt.allocate',
        'money.receipt.view',
    ]);
};

$assignManagerMember = static function (Company $company, User $member): void {
    CompanyUser::create(['company_id' => $company->id, 'user_id' => $member->id, 'status' => 'active', 'is_owner' => false]);
    setPermissionsTeamId($company->id);
    $member->unsetRelation('roles')->unsetRelation('permissions')->assignRole('Manager');
    $member->givePermissionTo([
        'sales.invoice.create',
        'sales.invoice.post',
        'sales.invoice.view',
        'money.receipt.create',
        'money.receipt.allocate',
        'money.receipt.view',
        'inventory.stock.view',
        'inventory.stock.adjust',
        'inventory.stock.transfer',
        'purchasing.purchase.view', 'purchasing.cost.view',
        'purchasing.purchase.create', 'purchasing.purchase.post', 'money.vendor_payment.create',
        'money.expense.view',
        'money.expense.manage',
    ]);
};

$specs = [
    [
        'key' => 'ils_exclusive',
        'currency' => 'ILS',
        'offline_tax_mode' => 'exclusive',
        'with_taxes' => true,
        'with_low_stock' => true,
        'with_online_reject_stock' => true,
        'with_extra_members' => true,
        'expected_sales' => 7,
        'expected_rejected_online_receipts' => 3,
    ],
    [
        'key' => 'jod_inclusive',
        'currency' => 'JOD',
        'offline_tax_mode' => 'inclusive',
        'with_taxes' => true,
        'with_low_stock' => false,
        'with_online_reject_stock' => false,
        'with_extra_members' => false,
        'expected_sales' => 5,
        'expected_rejected_online_receipts' => 0,
    ],
    [
        'key' => 'ils_notax',
        'currency' => 'ILS',
        'offline_tax_mode' => 'notax',
        'with_taxes' => false,
        'with_low_stock' => false,
        'with_online_reject_stock' => false,
        'with_extra_members' => false,
        'expected_sales' => 3,
        'expected_rejected_online_receipts' => 0,
    ],
];

$fixtures = [];
foreach ($specs as $spec) {
    $currency = $spec['currency'];
    $company = app(CreateCompanyAction::class)->execute($owner, [
        'name_ar' => 'اختبار',
        'name_en' => 'Synthetic paired fixture '.$spec['key'],
        'base_currency_code' => $currency,
    ]);
    auth()->setUser($owner);
    app(CompanyContext::class)->setCompany($company, $owner);
    app(CompanyRoleService::class)->ensurePermissionsExist();
    app(CompanyRoleService::class)->seedCompanyRoles($company);
    setPermissionsTeamId($company->id);
    $owner->unsetRelation('roles')->unsetRelation('permissions')->assignRole('Owner');

    $assignSalesMember($company, $staff);
    if ($spec['with_extra_members']) {
        $assignSalesMember($company, $otherStaff);
        $assignSalesMember($company, $deviceStaff);
        $assignManagerMember($company, $managerStaff);
        $parent = LedgerAccount::where('company_id', $company->id)->where('system_key', 'operating_expense_parent')->firstOrFail();
        $ledger = LedgerAccount::firstOrCreate([
            'company_id' => $company->id, 'parent_id' => $parent->id, 'account_type' => LedgerAccount::TYPE_EXPENSE,
            'is_control' => false, 'active' => true,
        ], [
            'code' => '6010', 'name_ar' => 'مصاريف تشغيلية', 'name_en' => 'Operating expenses',
            'normal_balance' => LedgerAccount::BALANCE_DEBIT, 'is_system' => false,
        ]);
        app(App\Actions\Expenses\CreateExpenseCategoryAction::class)->execute($company, $owner, [
            'code' => 'PAIR-UTIL', 'name_ar' => 'مياه', 'name_en' => 'Water', 'ledger_account_id' => $ledger->id,
        ]);

    }

    $customer = app(CustomerCatalogService::class)->save($company, $owner, [
        'name_ar' => 'نقدي',
        'name_en' => 'Synthetic walk in',
        'default_currency_code' => $currency,
        'preferred_locale' => 'en',
        'status' => 'active',
    ]);
    $warehouse = Warehouse::where('company_id', $company->id)->where('is_default', true)->firstOrFail();
    $unit = Unit::where('company_id', $company->id)->where('code', 'piece')->firstOrFail();
    $unit = app(ProductCatalogService::class)->updateUnit($company, $unit, [
        'allows_fraction' => true,
        'decimal_places' => 6,
    ]);

    $createStockProduct = static function (string $sku, string $nameEn, string $openingQty, ?string $purchaseCost = null) use ($company, $unit, $warehouse, $owner): Product {
        $product = app(ProductCatalogService::class)->createProduct($company, [
            'base_unit_id' => $unit->id,
            'name_ar' => 'اختبار',
            'name_en' => $nameEn,
            'sku' => $sku,
            'product_type' => Product::TYPE_STOCK,
            'track_stock' => true,
            'default_sale_price_base' => '10.000000',
            'default_purchase_cost_base' => $purchaseCost,
            'active' => true,
        ], (int) $owner->id);
        app(PostOpeningStockAction::class)->execute(
            company: $company,
            product: $product,
            warehouse: $warehouse,
            quantity: Quantity::of($openingQty),
            unitCostBase: '2.000000',
            user: $owner,
            idempotencyKey: 'paired-'.$sku,
        );
        return $product;
    };

    $product = $createStockProduct('PAIRED-'.strtoupper($spec['key']), 'Synthetic stock', '100.000000');
    $lowStockProduct = $spec['with_low_stock']
        ? $createStockProduct('PAIRED-LOW-'.strtoupper($spec['key']), 'Synthetic limited stock', '1.000000')
        : null;
    $onlineRejectProduct = !empty($spec['with_online_reject_stock'])
        ? $createStockProduct('PAIRED-ONLINE-REJECT-'.strtoupper($spec['key']), 'Synthetic online reject stock', '1.000000', '2.123456')
        : null;

    $taxExclusive = null;
    $taxInclusive = null;
    if ($spec['with_taxes']) {
        $taxOutput = LedgerAccount::where('company_id', $company->id)->where('system_key', 'tax_output')->firstOrFail();
        $taxExclusive = app(SaveTaxRateAction::class)->execute($company, $owner, [
            'code' => 'VAT16EX',
            'name_ar' => 'ضريبة 16% مضافة',
            'name_en' => 'VAT 16% Exclusive',
            'calculation' => 'exclusive',
            'rate' => '16',
            'sales_tax_account_id' => $taxOutput->id,
            'purchase_tax_account_id' => null,
            'active' => true,
        ]);
        $taxInclusive = app(SaveTaxRateAction::class)->execute($company, $owner, [
            'code' => 'VAT16IN',
            'name_ar' => 'ضريبة 16% شاملة',
            'name_en' => 'VAT 16% Inclusive',
            'calculation' => 'inclusive',
            'rate' => '16',
            'sales_tax_account_id' => $taxOutput->id,
            'purchase_tax_account_id' => null,
            'active' => true,
        ]);
    }

    $defaultTaxRateId = match ($spec['offline_tax_mode']) {
        'exclusive' => $taxExclusive?->id,
        'inclusive' => $taxInclusive?->id,
        default => null,
    };

    $cash = MoneyAccount::where('company_id', $company->id)
        ->where('account_type', MoneyAccount::TYPE_CASH)
        ->where('currency_code', $currency)
        ->firstOrFail();

    // Explicit synthetic-only limits; these are not production recommendations.
    CompanyMobileSetting::updateOrCreate(['company_id' => $company->id], [
        'walk_in_customer_id' => $customer->id,
        'default_warehouse_id' => $warehouse->id,
        'approved_cash_account_id' => $cash->id,
        'default_tax_rate_id' => $defaultTaxRateId,
        'offline_policy_enabled' => true,
        'offline_cash_only' => true,
        'max_offline_hours' => 1,
        'max_offline_sales_count' => 10,
        'max_offline_total_amount' => '1000.000000',
    ]);

    $purchase = [];
    if ($spec['with_extra_members']) {
        $vendor = app(App\Services\Purchasing\VendorCatalogService::class)->save($company, $owner, [
            'name_ar' => 'مورد تجريبي', 'name_en' => 'Paired vendor', 'default_currency_code' => $currency,
        ]);
        $purchase = [
            'purchase_vendor' => (string) $vendor->public_id,
            'paid_purchase_product' => (string) $createStockProduct('PAIR-PAID', 'Paid purchase only', '1.000000')->public_id,
            'purchase_product' => (string) $createStockProduct('PAIR-PURCH', 'Purchase only', '1.000000')->public_id,
        ];
    }
    $registered = $spec['key'] === 'ils_notax'
        ? app(CustomerCatalogService::class)->save($company, $owner, [
            'name_ar' => 'عميل مسجل',
            'name_en' => 'Synthetic registered customer',
            'credit_limit' => '8.134567',
            'default_currency_code' => $currency,
            'preferred_locale' => 'en',
            'status' => 'active',
        ])
        : null;
    $fixtures[] = [
        'registered_customer' => $registered?->public_id,
        ...$purchase,
        'key' => $spec['key'],
        'company' => (string) $company->public_id,
        'currency' => $currency,
        'offline_tax_mode' => $spec['offline_tax_mode'],
        'product' => (string) $product->public_id,
        'low_stock_product' => $lowStockProduct ? (string) $lowStockProduct->public_id : null,
        'online_reject_product' => $onlineRejectProduct ? (string) $onlineRejectProduct->public_id : null,
        'tax_exclusive' => $taxExclusive ? (string) $taxExclusive->public_id : null,
        'tax_inclusive' => $taxInclusive ? (string) $taxInclusive->public_id : null,
        'expected_sales' => $spec['expected_sales'],
        'expected_rejected_online_receipts' => $spec['expected_rejected_online_receipts'],
    ];

    auth()->forgetUser();
    app(CompanyContext::class)->clearSessionless();
}

$foreignCompany = app(CreateCompanyAction::class)->execute($foreignOwner, [
    'name_ar' => 'شركة أجنبية',
    'name_en' => 'Synthetic foreign tenant',
    'base_currency_code' => 'ILS',
]);
auth()->setUser($foreignOwner);
app(CompanyContext::class)->setCompany($foreignCompany, $foreignOwner);
setPermissionsTeamId($foreignCompany->id);
$foreignOwner->unsetRelation('roles')->unsetRelation('permissions');
$foreignCustomer = app(CustomerCatalogService::class)->save($foreignCompany, $foreignOwner, [
    'name_ar' => 'نقدي',
    'name_en' => 'Foreign walk in',
    'default_currency_code' => 'ILS',
    'preferred_locale' => 'en',
    'status' => 'active',
]);
$foreignWarehouse = Warehouse::where('company_id', $foreignCompany->id)->where('is_default', true)->firstOrFail();
$foreignCash = MoneyAccount::where('company_id', $foreignCompany->id)
    ->where('account_type', MoneyAccount::TYPE_CASH)
    ->where('currency_code', 'ILS')
    ->firstOrFail();
CompanyMobileSetting::updateOrCreate(['company_id' => $foreignCompany->id], [
    'walk_in_customer_id' => $foreignCustomer->id,
    'default_warehouse_id' => $foreignWarehouse->id,
    'approved_cash_account_id' => $foreignCash->id,
    'default_tax_rate_id' => null,
    'offline_policy_enabled' => true,
    'offline_cash_only' => true,
    'max_offline_hours' => 1,
    'max_offline_sales_count' => 10,
    'max_offline_total_amount' => '1000.000000',
]);
auth()->forgetUser();
app(CompanyContext::class)->clearSessionless();

$dir = (string) getenv('PAIRED_PRIVATE_DIR');
file_put_contents($dir.'/credentials.json', json_encode([
    'email' => $staff->email,
    'password' => $staffCreds['password'],
    'other_email' => $otherStaff->email,
    'other_password' => $otherStaffCreds['password'],
    'device_email' => $deviceStaff->email,
    'device_password' => $deviceStaffCreds['password'],
    'manager_email' => $managerStaff->email,
    'manager_password' => $managerCreds['password'],
], JSON_THROW_ON_ERROR));

file_put_contents($dir.'/handoff.json', json_encode([
    'backend' => $sha,
    'origin' => 'http://127.0.0.1:18400',
    'credentials' => $dir.'/credentials.json',
    'device' => (string) Str::uuid(),
    'second_device' => (string) Str::uuid(),
    'other_device' => (string) Str::uuid(),
    'revoked_device' => (string) Str::uuid(),
    'manager_device' => (string) Str::uuid(),
    'manager_actor' => (string) $managerStaff->public_id,
    'expires' => time() + 900,
    'foreign_company' => (string) $foreignCompany->public_id,
    'fixtures' => $fixtures,
], JSON_THROW_ON_ERROR));
