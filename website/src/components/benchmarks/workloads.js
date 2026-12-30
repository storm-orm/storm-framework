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
    results: {jdbc: [169.9, 168.4, 171.4], storm: [176.1, 175.1, 177.2], jimmer: [186.0, 185.2, 187.0], hibernate: [189.4, 188.3, 191.0], jooq: [197.4, 196.0, 197.6], ktorm: [202.5, 201.2, 203.4], exposed: [339.8, 338.3, 342.6], exposedDao: [357.1, 354.7, 361.2]},
    mark: ['exposed', 'exposedDao'],
    note: '† Every read runs in a transaction, with a BEGIN and a COMMIT.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [946.6, 942.1, 952.0], hibernate: [964.9, 961.7, 975.1], storm: [966.2, 962.4, 975.6], jimmer: [967.8, 964.7, 980.5], jooq: [990.4, 989.1, 995.2], ktorm: [997.3, 985.7, 1013.5], exposed: [1156.4, 1148.5, 1175.4], exposedDao: [1191.9, 1170.5, 1205.4]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [738.2, 736.4, 746.2], hibernate: [756.8, 753.9, 770.3], storm: [761.8, 760.5, 768.7], jimmer: [773.2, 764.4, 781.8], ktorm: [776.9, 772.3, 784.7], jooq: [777.1, 773.4, 789.5], exposed: [935.9, 935.1, 940.8], exposedDao: [968.4, 959.1, 973.3]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [586.4, 585.4, 588.3], storm: [614.6, 611.9, 619.4], exposed: [623.2, 621.5, 625.8], hibernate: [623.6, 620.2, 627.8], ktorm: [639.2, 636.9, 645.2], jimmer: [642.8, 640.7, 649.1], exposedDao: [673.5, 672.2, 677.1], jooq: [771.9, 769.2, 776.9]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [509.6, 507.0, 513.0], storm: [528.2, 523.0, 533.1], exposed: [536.2, 533.9, 541.2], hibernate: [546.8, 542.6, 550.8], jimmer: [547.3, 544.3, 550.6], ktorm: [558.1, 556.9, 565.1], exposedDao: [565.4, 559.6, 573.2], jooq: [691.7, 688.3, 698.9]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2413.9, 2397.1, 2441.6], storm: [2659.5, 2639.7, 2670.5], ktorm: [2712.7, 2664.2, 2753.5], exposed: [2733.4, 2715.9, 2778.5], exposedDao: [2810.9, 2778.7, 2848.5], jooq: [2847.4, 2826.9, 2874.1], hibernate: [3825.0, 3797.0, 3876.9], jimmer: [3833.0, 3810.8, 3850.5]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3333.7, 3293.3, 3343.2], storm: [3505.5, 3486.0, 3571.2], ktorm: [3597.7, 3581.5, 3628.6], exposed: [3707.0, 3688.8, 3745.3], jooq: [3753.7, 3708.0, 3773.7], hibernate: [5970.5, 5963.0, 6035.9], jimmer: [5997.6, 5961.0, 6043.3], exposedDao: [6797.3, 6720.8, 6974.1]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [380.7, 377.1, 385.4], storm: [436.3, 433.6, 437.4], jooq: [437.4, 434.1, 438.4], hibernate: [483.3, 477.7, 486.0], exposed: [608.6, 601.8, 614.1], jimmer: [869.2, 867.4, 879.9], exposedDao: [903.5, 897.2, 910.1], ktorm: [1023.8, 1008.0, 1026.6]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [619.9, 618.4, 641.2], jimmer: [653.7, 651.8, 660.7], storm: [664.6, 651.9, 667.5], jooq: [677.2, 669.7, 688.9], hibernate: [686.0, 684.5, 693.6], ktorm: [794.7, 789.8, 806.5], exposedDao: [804.8, 800.1, 820.4], exposed: [858.7, 852.2, 866.3]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [730.1, 719.3, 737.5], jimmer: [816.7, 811.2, 837.6], jooq: [824.7, 823.7, 855.0], storm: [850.7, 835.4, 859.7], exposed: [1045.4, 1042.5, 1079.0], hibernate: [1075.3, 1044.8, 1080.1], ktorm: [1238.1, 1233.6, 1251.5], exposedDao: [1455.4, 1434.8, 1466.4]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2409.4, 2381.3, 2420.1], storm: [2844.9, 2777.8, 2875.1], jimmer: [2948.9, 2918.6, 2979.5], jooq: [3016.4, 2997.1, 3045.6], exposed: [3707.9, 3659.0, 3716.4], hibernate: [4961.0, 4819.2, 5093.3], exposedDao: [5875.1, 5771.6, 6022.9], ktorm: [6715.6, 6642.8, 6822.0]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jdbc: [605.7, 596.4, 614.4], storm: [689.6, 686.7, 694.2], jimmer: [782.4, 774.1, 787.1], jooq: [874.2, 870.0, 882.3], exposed: [1018.4, 1006.6, 1022.7], ktorm: [1217.8, 1207.3, 1228.1], exposedDao: [1281.4, 1273.8, 1296.0], hibernate: [1332.3, 1329.5, 1348.1]},
  },
  {
    id: 'manyToMany',
    title: 'Many-to-many',
    desc: 'Load the vets of a city, each with their list of specialties, through a coupling table.',
    results: {jdbc: [422.9, 418.6, 432.3], storm: [462.8, 461.2, 465.5], jooq: [489.7, 487.0, 492.7], hibernate: [538.4, 537.2, 545.2], ktorm: [645.1, 640.8, 648.2], jimmer: [676.0, 665.6, 689.3], exposed: [708.1, 694.5, 712.2], exposedDao: [925.3, 916.5, 927.0]},
  },
];
