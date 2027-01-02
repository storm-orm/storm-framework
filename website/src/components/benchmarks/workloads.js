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
    results: {jdbc: [171.5, 169.8, 172.1], storm: [177.7, 176.9, 179.5], jimmer: [186.2, 186.1, 187.0], hibernate: [190.2, 190.0, 193.2], jooq: [198.1, 196.3, 200.0], ktorm: [204.0, 202.6, 206.4], exposed: [340.0, 339.0, 341.0], exposedDao: [356.4, 355.0, 359.7]},
    mark: ['exposed', 'exposedDao'],
    note: '† Every read runs in a transaction, with a BEGIN and a COMMIT.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [948.5, 944.6, 957.0], hibernate: [966.5, 961.7, 969.7], storm: [968.8, 964.0, 973.9], jimmer: [979.4, 967.4, 981.8], ktorm: [1003.6, 988.3, 1018.1], jooq: [1004.8, 988.1, 1015.9], exposed: [1153.9, 1148.2, 1179.8], exposedDao: [1175.8, 1173.3, 1191.6]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [738.1, 735.6, 738.9], hibernate: [754.0, 751.8, 766.1], storm: [765.5, 756.6, 767.7], jimmer: [769.3, 764.8, 775.1], ktorm: [769.9, 768.2, 772.7], jooq: [775.3, 772.3, 783.7], exposed: [936.0, 935.3, 943.1], exposedDao: [956.2, 955.9, 962.7]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [595.2, 590.6, 599.8], storm: [618.9, 617.4, 622.2], hibernate: [625.9, 625.2, 635.4], exposed: [629.5, 627.4, 636.2], ktorm: [643.0, 641.3, 646.8], jimmer: [647.4, 644.8, 654.2], exposedDao: [677.4, 675.4, 680.2], jooq: [777.2, 775.3, 780.0]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [512.3, 509.8, 515.9], storm: [532.2, 530.9, 532.8], exposed: [539.1, 537.8, 544.7], jimmer: [551.5, 550.9, 557.8], hibernate: [552.1, 551.4, 555.7], ktorm: [560.6, 560.5, 562.3], exposedDao: [565.7, 564.1, 576.5], jooq: [699.6, 696.0, 700.0]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2426.6, 2421.9, 2478.6], storm: [2648.2, 2630.8, 2683.6], ktorm: [2707.7, 2663.7, 2770.1], exposed: [2744.4, 2728.2, 2783.2], exposedDao: [2814.1, 2782.0, 2852.0], jooq: [2860.6, 2827.0, 2887.2], hibernate: [3851.8, 3832.0, 3855.3], jimmer: [3855.9, 3840.0, 3885.6]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3388.8, 3367.9, 3405.8], storm: [3538.8, 3515.8, 3543.0], ktorm: [3639.8, 3606.4, 3681.8], jooq: [3742.5, 3734.2, 3799.5], exposed: [3754.0, 3720.7, 3801.6], hibernate: [6005.6, 5995.8, 6022.4], jimmer: [6060.8, 6001.2, 6065.6], exposedDao: [6762.4, 6748.5, 6885.8]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [379.7, 378.8, 382.4], storm: [433.2, 431.5, 436.1], jooq: [436.0, 434.2, 440.0], hibernate: [474.3, 472.9, 477.4], exposed: [601.0, 599.6, 610.9], jimmer: [862.8, 861.9, 872.3], exposedDao: [906.5, 898.0, 912.7], ktorm: [1017.6, 1002.9, 1023.0]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [627.8, 621.2, 639.3], jimmer: [655.1, 643.0, 658.0], storm: [661.8, 646.6, 666.0], hibernate: [680.7, 678.4, 682.6], jooq: [681.9, 675.3, 688.5], ktorm: [802.5, 788.7, 811.5], exposedDao: [805.3, 801.8, 813.5], exposed: [857.3, 855.2, 862.6]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [720.4, 715.9, 725.2], storm: [800.4, 794.5, 808.5], jimmer: [806.9, 803.6, 824.9], jooq: [817.0, 811.2, 824.2], hibernate: [1021.8, 1013.7, 1032.7], exposed: [1042.5, 1030.7, 1054.4], ktorm: [1224.4, 1198.1, 1236.4], exposedDao: [1450.7, 1431.4, 1462.3]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2419.3, 2408.8, 2435.3], storm: [2811.7, 2781.7, 2836.2], jimmer: [2947.6, 2941.0, 2951.5], jooq: [3035.3, 3029.5, 3072.2], exposed: [3753.3, 3696.0, 3818.6], hibernate: [5065.6, 5049.7, 5134.4], exposedDao: [5907.3, 5859.7, 6024.0], ktorm: [6779.7, 6643.5, 7177.3]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jdbc: [599.5, 597.9, 608.4], storm: [690.6, 680.5, 695.6], jimmer: [783.2, 778.4, 789.0], jooq: [868.4, 862.7, 871.7], exposed: [1008.3, 1007.2, 1014.7], ktorm: [1219.2, 1210.9, 1222.4], exposedDao: [1272.8, 1261.3, 1279.8], hibernate: [1308.2, 1297.1, 1327.7]},
  },
  {
    id: 'manyToMany',
    title: 'Many-to-many',
    desc: 'Load the vets of a city, each with their list of specialties, through a coupling table.',
    results: {jdbc: [421.9, 418.9, 435.6], storm: [458.8, 456.1, 462.8], jooq: [489.0, 484.4, 491.8], hibernate: [534.3, 532.2, 537.1], ktorm: [639.2, 632.7, 652.9], jimmer: [680.4, 672.9, 686.4], exposed: [699.2, 685.5, 712.5], exposedDao: [912.8, 906.5, 920.6]},
  },
];
