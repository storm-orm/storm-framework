// Results from the reproducible suite: one tuned PostgreSQL 17 container over TCP, JMH,
// 5 forks, 5x3s measured iterations, single thread. Values are the median fork in us/op, with
// the fork range [fastest–slowest] in brackets (see the benchmark repository's methodology). Rows are same-session comparisons; the bare SELECT 1 baseline measured ~120 us
// on this runner.
export const LIBS = {
  jdbc: {name: 'JDBC', cls: 'jdbc'},
  storm: {name: 'Storm', cls: 'storm'},
  hibernate: {name: 'Hibernate', cls: ''},
  jooq: {name: 'jOOQ', cls: ''},
  exposed: {name: 'Exposed', cls: ''},
  exposedDao: {name: 'Exposed DAO', cls: ''},
  ktorm: {name: 'Ktorm', cls: ''},
  jimmer: {name: 'Jimmer', cls: ''},
};

export const WORKLOADS = [
  {
    id: 'singleRowById',
    title: 'Primary key lookup',
    desc: 'Load one visit by primary key. The purest round-trip test: one query, one row.',
    results: {jdbc: [174.4, 171.9, 175.6], storm: [178.4, 177.9, 179.2], jimmer: [186.7, 185.2, 188.8], hibernate: [189.0, 188.1, 190.2], jooq: [197.7, 197.0, 199.5], ktorm: [204.4, 203.1, 206.1], exposed: [341.5, 340.7, 345.1], exposedDao: [357.7, 357.0, 360.7]},
    mark: ['exposed', 'exposedDao'],
    note: '† Transaction overhead.',
  },
  {
    id: 'projection',
    title: 'Projection',
    desc: 'Three columns across three tables into a flat DTO, one hundred rows.',
    results: {jdbc: [956.6, 948.2, 964.7], hibernate: [973.8, 969.2, 983.2], jimmer: [985.8, 974.3, 990.6], storm: [990.0, 979.6, 998.6], ktorm: [999.4, 994.2, 1006.7], jooq: [1008.5, 1002.1, 1015.0], exposed: [1165.4, 1156.6, 1169.0], exposedDao: [1182.3, 1178.4, 1187.4]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [598.8, 594.1, 602.5], hibernate: [622.3, 619.6, 626.8], storm: [623.5, 620.7, 628.0], exposed: [631.2, 627.0, 636.2], ktorm: [643.4, 643.0, 649.2], jimmer: [646.0, 644.3, 652.9], exposedDao: [678.7, 676.2, 683.4], jooq: [777.3, 776.6, 785.2]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [516.9, 514.3, 521.2], storm: [535.7, 534.5, 540.8], exposed: [541.6, 540.1, 546.2], hibernate: [550.4, 549.8, 556.5], jimmer: [555.7, 552.9, 559.1], ktorm: [565.1, 564.5, 566.8], exposedDao: [571.3, 567.4, 574.6], jooq: [702.4, 700.4, 709.6]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [784.4, 746.2, 799.9], hibernate: [938.9, 933.2, 942.1], jimmer: [949.8, 942.6, 967.7], storm: [957.0, 951.6, 961.2], ktorm: [960.7, 950.3, 964.1], jooq: [967.3, 962.9, 978.9], exposed: [1119.1, 1110.9, 1127.1], exposedDao: [1129.6, 1126.2, 1138.0]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2428.1, 2408.0, 2440.5], ktorm: [2678.6, 2666.3, 2717.2], storm: [2680.0, 2672.8, 2715.5], exposed: [2769.3, 2752.0, 2782.1], exposedDao: [2801.6, 2795.2, 2875.6], jooq: [2841.4, 2829.2, 2885.1], jimmer: [3870.1, 3865.5, 3932.7], hibernate: [3888.6, 3820.5, 3995.1]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jooq: [889.5, 881.2, 895.9], jdbc: [1072.4, 1054.7, 1076.1], storm: [1184.4, 1180.5, 1198.5], hibernate: [1330.4, 1322.0, 1339.5], exposed: [1365.9, 1364.2, 1379.9], jimmer: [1540.7, 1526.2, 1561.3], exposedDao: [1865.8, 1854.0, 1884.7], ktorm: [1913.6, 1890.8, 1952.0]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3375.7, 3364.6, 3396.8], storm: [3558.3, 3527.3, 3599.4], ktorm: [3616.8, 3605.8, 3637.8], exposed: [3767.3, 3751.5, 3779.4], jooq: [3778.2, 3771.6, 3813.2], hibernate: [5933.8, 5900.7, 5972.3], jimmer: [6065.7, 6021.9, 6140.1], exposedDao: [6716.1, 6700.6, 6755.8]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [385.2, 383.2, 388.7], storm: [456.4, 454.0, 456.6], hibernate: [482.0, 478.7, 486.0], jooq: [495.0, 494.4, 501.0], exposed: [613.8, 608.2, 618.8], jimmer: [865.1, 859.6, 868.4], exposedDao: [906.5, 905.3, 910.7], ktorm: [1016.6, 1009.9, 1024.3]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [640.0, 624.8, 646.2], storm: [662.4, 659.5, 679.4], jimmer: [688.4, 683.3, 698.6], hibernate: [703.5, 696.8, 709.9], jooq: [707.6, 706.6, 712.2], ktorm: [794.1, 791.8, 804.0], exposedDao: [855.5, 853.2, 866.2], exposed: [856.1, 855.0, 865.3]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [719.5, 719.4, 729.4], jimmer: [833.1, 832.8, 855.9], storm: [851.6, 849.2, 852.8], jooq: [1000.9, 997.0, 1005.0], hibernate: [1029.5, 1026.8, 1037.9], exposed: [1036.4, 1030.1, 1047.0], ktorm: [1233.1, 1228.8, 1246.0], exposedDao: [1866.2, 1863.8, 1899.0]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2417.2, 2407.5, 2430.2], jimmer: [2914.3, 2899.9, 2928.0], storm: [3263.7, 3239.5, 3305.3], exposed: [3783.0, 3750.7, 3846.9], jooq: [4561.9, 4538.8, 4616.3], hibernate: [5233.9, 5113.7, 5250.7], exposedDao: [6652.8, 6554.6, 6865.0], ktorm: [6894.5, 6816.7, 7050.2]},
  },
];
