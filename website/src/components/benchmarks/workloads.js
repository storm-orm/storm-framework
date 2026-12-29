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
    results: {jdbc: [170.5, 168.8, 172.3], storm: [176.3, 175.6, 177.0], jimmer: [185.7, 183.9, 187.0], hibernate: [189.4, 187.9, 191.3], jooq: [198.8, 198.4, 200.4], ktorm: [205.0, 204.4, 205.9], exposed: [340.2, 337.0, 344.9], exposedDao: [354.4, 352.9, 355.8]},
    mark: ['exposed', 'exposedDao'],
    note: '† Every read runs in a transaction, with a BEGIN and a COMMIT.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [950.2, 940.5, 959.8], jimmer: [970.0, 967.6, 974.1], hibernate: [972.0, 963.0, 978.5], storm: [973.5, 968.7, 991.6], ktorm: [998.9, 991.1, 1004.1], jooq: [1000.4, 995.3, 1004.3], exposed: [1150.2, 1145.9, 1169.3], exposedDao: [1177.0, 1167.1, 1178.5]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [741.1, 736.7, 746.5], hibernate: [755.2, 752.0, 761.1], storm: [762.0, 759.2, 768.8], ktorm: [772.4, 770.5, 777.2], jimmer: [772.8, 765.8, 779.0], jooq: [777.6, 774.8, 782.3], exposed: [939.9, 938.2, 942.5], exposedDao: [952.2, 949.9, 961.5]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [590.3, 584.2, 593.5], hibernate: [621.7, 619.9, 624.1], storm: [621.8, 616.2, 624.9], exposed: [633.4, 627.1, 640.3], jimmer: [645.1, 644.6, 647.9], ktorm: [647.6, 641.0, 648.7], exposedDao: [677.4, 673.6, 680.2], jooq: [785.5, 776.0, 790.5]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [512.6, 508.5, 514.9], exposed: [533.8, 532.3, 537.5], storm: [534.3, 529.6, 538.9], hibernate: [546.9, 543.7, 550.2], jimmer: [550.9, 550.1, 555.7], ktorm: [560.6, 559.9, 566.2], exposedDao: [566.0, 560.0, 576.6], jooq: [700.1, 692.2, 703.9]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2461.4, 2460.5, 2473.2], storm: [2674.6, 2649.9, 2682.7], ktorm: [2726.7, 2708.6, 2772.5], exposed: [2751.3, 2739.9, 2796.8], exposedDao: [2824.3, 2812.9, 2873.7], jooq: [2888.3, 2873.2, 2931.8], jimmer: [3875.2, 3859.4, 3885.5], hibernate: [3886.8, 3865.2, 3941.4]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3428.6, 3390.8, 3458.7], storm: [3588.5, 3538.7, 3645.0], ktorm: [3720.4, 3621.6, 3732.0], exposed: [3766.6, 3742.4, 3792.7], jooq: [3828.2, 3768.6, 3895.3], jimmer: [6029.2, 5997.2, 6067.0], hibernate: [6143.0, 6054.0, 6210.0], exposedDao: [6886.0, 6835.1, 6948.7]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [381.9, 377.1, 383.2], storm: [437.8, 434.3, 439.5], hibernate: [479.3, 477.6, 480.7], jooq: [487.5, 483.5, 491.0], exposed: [609.7, 607.5, 621.5], jimmer: [876.1, 870.5, 893.7], exposedDao: [909.2, 892.6, 913.8], ktorm: [1008.1, 1004.4, 1026.1]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [633.7, 622.4, 648.0], jimmer: [660.7, 654.5, 661.4], storm: [664.5, 659.6, 667.4], hibernate: [686.9, 681.0, 692.8], jooq: [727.1, 713.9, 735.3], ktorm: [791.3, 788.9, 815.2], exposedDao: [800.3, 794.6, 803.5], exposed: [855.4, 847.4, 862.8]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [732.6, 730.9, 734.3], jimmer: [805.9, 800.5, 812.6], storm: [811.9, 810.0, 833.5], jooq: [978.0, 969.5, 984.0], hibernate: [1020.1, 1012.1, 1031.2], exposed: [1034.3, 1030.4, 1045.2], ktorm: [1225.4, 1216.7, 1240.9], exposedDao: [1456.7, 1437.1, 1467.1]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2417.4, 2409.3, 2441.6], storm: [2805.6, 2786.1, 2852.3], jimmer: [2956.4, 2907.6, 3053.2], exposed: [3799.8, 3707.6, 3808.8], jooq: [4475.9, 4433.5, 4518.6], hibernate: [4970.4, 4837.2, 5345.7], exposedDao: [5847.5, 5843.3, 5970.4], ktorm: [6950.3, 6720.5, 6994.1]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jdbc: [611.2, 599.4, 615.8], storm: [693.9, 684.0, 709.8], jooq: [872.9, 869.4, 878.8], exposedDao: [1269.7, 1266.2, 1288.8], hibernate: [1317.6, 1311.6, 1333.0], exposed: [1368.7, 1359.9, 1376.3], jimmer: [1546.6, 1542.5, 1568.3], ktorm: [1944.2, 1904.8, 1955.9]},
  },
  {
    id: 'manyToMany',
    title: 'Many-to-many',
    desc: 'Load the vets of a city, each with their list of specialties, through a coupling table.',
    results: {jdbc: [427.5, 423.8, 440.8], storm: [465.2, 461.2, 478.5], hibernate: [544.0, 540.6, 546.1], exposed: [694.3, 689.3, 702.7], ktorm: [757.3, 750.5, 764.4], exposedDao: [917.1, 913.1, 923.8], jooq: [1414.3, 1406.2, 1430.9], jimmer: [1517.6, 1509.9, 1537.4]},
  },
];
