CREATE TABLE `txns` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `account` TEXT NOT NULL, `direction` TEXT NOT NULL, `amount` INTEGER NOT NULL, `fee` INTEGER NOT NULL, `balanceAfter` INTEGER, `counterparty` TEXT, `trxId` TEXT, `category` TEXT NOT NULL, `note` TEXT, `timestamp` INTEGER NOT NULL, `source` TEXT NOT NULL, `sender` TEXT, `body` TEXT, `dedupeKey` TEXT NOT NULL, `deleted` INTEGER NOT NULL);
CREATE UNIQUE INDEX IF NOT EXISTS `index_txns_dedupeKey` ON `txns` (`dedupeKey`);
CREATE INDEX IF NOT EXISTS `index_txns_timestamp` ON `txns` (`timestamp`);
CREATE TABLE `balances` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `account` TEXT NOT NULL, `amount` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, `dedupeKey` TEXT NOT NULL);
CREATE UNIQUE INDEX IF NOT EXISTS `index_balances_dedupeKey` ON `balances` (`dedupeKey`);
CREATE INDEX IF NOT EXISTS `index_balances_account` ON `balances` (`account`);
CREATE TABLE `unmatched` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `account` TEXT NOT NULL, `sender` TEXT NOT NULL, `body` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `dedupeKey` TEXT NOT NULL);
CREATE UNIQUE INDEX IF NOT EXISTS `index_unmatched_dedupeKey` ON `unmatched` (`dedupeKey`);
CREATE TABLE `rules` (`keyword` TEXT PRIMARY KEY NOT NULL, `category` TEXT NOT NULL);
